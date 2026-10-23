package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentReadinessService.Check;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentReadinessService.State;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import com.smartcattle.core_service.integration.attachment.AttachmentScanner;
import com.smartcattle.core_service.integration.attachment.AttachmentValidation;
import com.smartcattle.core_service.integration.attachment.AttachmentValidationMain;
import com.smartcattle.core_service.integration.attachment.BoundedProcessAttachmentValidation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AttachmentReadinessServiceTest {
    @TempDir Path temp;
    private final AttachmentObjectStorage storage = mock(AttachmentObjectStorage.class);
    private final AttachmentValidation valid = (path, type, size) -> new AttachmentValidation.Result(AttachmentValidation.Outcome.VALID, type);
    private final AttachmentScanner clean = (path, size) -> AttachmentScanner.Result.CLEAN;

    @Test void disabledNeverTouchesDependenciesOrSpool() throws Exception {
        AttachmentValidation parser = mock(AttachmentValidation.class);
        AttachmentScanner scanner = mock(AttachmentScanner.class);
        var service = new AttachmentReadinessService(new AttachmentProperties(false, 0, 0), storage, parser, scanner,
                temp.resolve("not-created").toString());
        var report = service.snapshot();
        assertThat(report.state()).isEqualTo(State.DISABLED);
        assertThat(report.storage()).isEqualTo(Check.NOT_CHECKED);
        assertThat(report.parser()).isEqualTo(Check.NOT_CHECKED);
        assertThat(report.scanner()).isEqualTo(Check.NOT_CHECKED);
        verifyNoInteractions(storage, parser, scanner);
        assertEmptySpool();
    }

    @Test void realIsolatedParserAcceptsGeneratedProbeAndCleanupPreservesUnrelatedFile() throws Exception {
        when(storage.probeAvailable()).thenReturn(true);
        Path sentinel = Files.writeString(temp.resolve("do-not-delete"), "user-owned");
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        try (var parser = new BoundedProcessAttachmentValidation(classpath, AttachmentValidationMain.class.getName(),
                temp, Duration.ofSeconds(5))) {
            assertThat(service(parser, clean).snapshot().state()).isEqualTo(State.DEPENDENCIES_READY);
        }
        assertThat(Files.readString(sentinel)).isEqualTo("user-owned");
        try (var paths = Files.list(temp)) { assertThat(paths.toList()).containsExactly(sentinel); }
    }

    @Test void healthyDependenciesProbeRealValidPngThenRemoveOwnedFileWithoutClaimingPrivacy() throws Exception {
        when(storage.probeAvailable()).thenReturn(true);
        AtomicReference<Path> owned = new AtomicReference<>();
        AttachmentValidation parser = (path, type, size) -> {
            try {
                assertThat(path.getParent()).isEqualTo(temp);
                assertThat(Files.size(path)).isEqualTo(size).isLessThan(1024);
                assertThat(ImageIO.read(path.toFile()).getWidth()).isEqualTo(1);
                assertThat(type).isEqualTo("image/png");
                owned.set(path);
            } catch (Exception exception) { throw new AssertionError(exception); }
            return new AttachmentValidation.Result(AttachmentValidation.Outcome.VALID, type);
        };
        Instant started = Instant.now();
        var report = service(parser, clean).snapshot();
        assertThat(report.state()).isEqualTo(State.DEPENDENCIES_READY);
        assertThat(report.storage()).isEqualTo(Check.AVAILABLE);
        assertThat(report.parser()).isEqualTo(Check.AVAILABLE);
        assertThat(report.scanner()).isEqualTo(Check.AVAILABLE);
        assertThat(report.privateAccess()).isEqualTo("REQUIRES_OPERATOR_VERIFICATION");
        assertThat(report.checkedAt()).isBetween(started, Instant.now());
        assertThat(owned.get()).doesNotExist();
        assertEmptySpool();
    }

    @Test void inaccessibleBucketDoesNotRunParserOrScanner() throws Exception {
        AttachmentValidation parser = mock(AttachmentValidation.class);
        AttachmentScanner scanner = mock(AttachmentScanner.class);
        var report = service(parser, scanner).snapshot();
        assertThat(report.state()).isEqualTo(State.UNAVAILABLE);
        assertThat(report.storage()).isEqualTo(Check.UNAVAILABLE);
        assertThat(report.parser()).isEqualTo(Check.NOT_CHECKED);
        assertThat(report.scanner()).isEqualTo(Check.NOT_CHECKED);
        verifyNoInteractions(parser, scanner);
        assertEmptySpool();
    }

    @ParameterizedTest
    @EnumSource(value = AttachmentValidation.Outcome.class, names = {"REJECTED", "UNAVAILABLE"})
    void unsuccessfulParserDoesNotRunScanner(AttachmentValidation.Outcome outcome) throws Exception {
        when(storage.probeAvailable()).thenReturn(true);
        AttachmentScanner scanner = mock(AttachmentScanner.class);
        var report = service((p, t, s) -> new AttachmentValidation.Result(outcome, null), scanner).snapshot();
        assertThat(report.state()).isEqualTo(State.UNAVAILABLE);
        assertThat(report.parser()).isEqualTo(Check.UNAVAILABLE);
        assertThat(report.scanner()).isEqualTo(Check.NOT_CHECKED);
        verifyNoInteractions(scanner);
        assertEmptySpool();
    }

    @ParameterizedTest
    @EnumSource(value = AttachmentScanner.Result.class, names = {"MALWARE", "INCOMPLETE", "UNAVAILABLE"})
    void scannerMustReturnExactlyClean(AttachmentScanner.Result outcome) throws Exception {
        when(storage.probeAvailable()).thenReturn(true);
        var report = service(valid, (p, s) -> outcome).snapshot();
        assertThat(report.state()).isEqualTo(State.UNAVAILABLE);
        assertThat(report.parser()).isEqualTo(Check.AVAILABLE);
        assertThat(report.scanner()).isEqualTo(Check.UNAVAILABLE);
        assertEmptySpool();
    }

    @Test void providerFailureNeverLeaksConfigurationAndNextProbeCanRun() throws Exception {
        when(storage.probeAvailable()).thenThrow(new IllegalStateException("secret-bucket-or-credential"))
                .thenReturn(true);
        var service = service(valid, clean);
        var report = service.snapshot();
        assertThat(report.state()).isEqualTo(State.UNAVAILABLE);
        assertThat(report.storage()).isEqualTo(Check.UNAVAILABLE);
        assertThat(report.toString()).doesNotContain("secret-bucket-or-credential");
        assertThat(service.snapshot().state()).isEqualTo(State.DEPENDENCIES_READY);
        assertEmptySpool();
    }

    @Test void failingParserRemovesProbeFileAndReleasesPermit() throws Exception {
        when(storage.probeAvailable()).thenReturn(true);
        var service = service((p, t, s) -> { throw new IllegalStateException("sensitive-path"); }, clean);
        assertThat(service.snapshot().parser()).isEqualTo(Check.UNAVAILABLE);
        assertThat(service.snapshot().state()).isEqualTo(State.UNAVAILABLE);
        assertEmptySpool();
    }

    @Test void onlyOneProbeRunsWhileOtherRequestsReturnBusyWithoutQueueing() throws Exception {
        when(storage.probeAvailable()).thenReturn(true);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AttachmentValidation parser = (p, t, s) -> {
            entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("fixture timeout"); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new AssertionError(exception); }
            return new AttachmentValidation.Result(AttachmentValidation.Outcome.VALID, t);
        };
        var service = service(parser, clean);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(service::snapshot);
            try {
                assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
                var concurrent = service.snapshot();
                assertThat(concurrent.state()).isEqualTo(State.BUSY);
                assertThat(concurrent.storage()).isEqualTo(Check.NOT_CHECKED);
            } finally { release.countDown(); }
            assertThat(first.get(5, TimeUnit.SECONDS).state()).isEqualTo(State.DEPENDENCIES_READY);
        }
        assertThat(service.snapshot().state()).isEqualTo(State.DEPENDENCIES_READY);
        assertEmptySpool();
    }

    private AttachmentReadinessService service(AttachmentValidation parser, AttachmentScanner scanner) {
        return new AttachmentReadinessService(new AttachmentProperties(true, 1024, 1024), storage, parser, scanner, temp.toString());
    }
    private void assertEmptySpool() throws Exception {
        try (var paths = Files.list(temp)) { assertThat(paths.toList()).isEmpty(); }
    }
}
