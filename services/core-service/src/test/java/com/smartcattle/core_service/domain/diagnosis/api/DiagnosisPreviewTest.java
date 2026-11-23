package com.smartcattle.core_service.domain.diagnosis.api;

import com.smartcattle.core_service.integration.ai.VisionResult;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class DiagnosisPreviewTest {
    private static final UUID FARM = UUID.randomUUID(), USER = UUID.randomUUID(), CATTLE = UUID.randomUUID();
    private static final Instant START = Instant.parse("2026-09-11T12:00:00Z");
    private static final Duration TTL = Duration.ofMinutes(15), LEASE = Duration.ofSeconds(30);
    private static final VisionResult RESULT = new VisionResult(VisionResult.Label.LSD, 87.5, "test-model",
        "LSD", "Preliminary image label", false, 12.5, "Not a clinical diagnosis");

    private DiagnosisPreview preview() {
        return DiagnosisPreview.create(UUID.randomUUID(), FARM, CATTLE, USER, RESULT,
            "a".repeat(64), "image/png", "Observed today", START, TTL);
    }

    private void fails(Runnable action, DiagnosisPreviewException.Reason reason) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(DiagnosisPreviewException.class,
            failure -> assertThat(failure.reason()).isEqualTo(reason));
    }

    @Test void analysisStartsAsTemporarySnapshotWithoutSavedIdentity() {
        var pending = preview();
        assertThat(pending.state()).isEqualTo(DiagnosisPreview.State.PENDING_SAVE);
        assertThat(pending.version()).isZero();
        assertThat(pending.result()).isSameAs(RESULT);
        assertThat(pending.expiresAt()).isEqualTo(START.plus(TTL));
        assertThat(pending.diagnosisId()).isNull();
        assertThat(pending.attemptToken()).isNull();
        assertThat(pending.leaseExpiresAt()).isNull();
    }

    @Test void accessIsBoundToBothInitiatorAndFarmIncludingSavedReplay() {
        var pending = preview();
        fails(() -> pending.authorize(UUID.randomUUID(), USER), DiagnosisPreviewException.Reason.NOT_ACCESSIBLE);
        fails(() -> pending.authorize(FARM, UUID.randomUUID()), DiagnosisPreviewException.Reason.NOT_ACCESSIBLE);
        fails(() -> pending.authorize(null, USER), DiagnosisPreviewException.Reason.NOT_ACCESSIBLE);
        var attempt = UUID.randomUUID();
        var saved = pending.reserve(FARM, USER, attempt, START, LEASE).complete(attempt, START.plusSeconds(1));
        fails(() -> saved.reserve(FARM, UUID.randomUUID(), UUID.randomUUID(), START, LEASE),
            DiagnosisPreviewException.Reason.NOT_ACCESSIBLE);
    }

    @Test void reservationIsImmutableAndReplayDoesNotExtendLeaseOrVersion() {
        var original = preview();
        var token = UUID.randomUUID();
        var reserved = original.reserve(FARM, USER, token, START, LEASE);
        assertThat(original.state()).isEqualTo(DiagnosisPreview.State.PENDING_SAVE);
        assertThat(reserved.state()).isEqualTo(DiagnosisPreview.State.SAVING);
        assertThat(reserved.version()).isEqualTo(1);
        assertThat(reserved.result()).isSameAs(original.result());
        assertThat(reserved.imageSha256()).isEqualTo(original.imageSha256());
        assertThat(reserved.reserve(FARM, USER, token, START.plusSeconds(1), LEASE)).isSameAs(reserved);
        fails(() -> reserved.reserve(FARM, USER, UUID.randomUUID(), START.plusSeconds(1), LEASE),
            DiagnosisPreviewException.Reason.SAVE_IN_PROGRESS);
    }

    @Test void aNewAttemptCanTakeOverAnExpiredLeaseButOldTokenCannotModifyIt() {
        var oldToken = UUID.randomUUID();
        var first = preview().reserve(FARM, USER, oldToken, START, LEASE);
        var newToken = UUID.randomUUID();
        var second = first.reserve(FARM, USER, newToken, START.plus(LEASE), LEASE);
        assertThat(second.version()).isEqualTo(2);
        assertThat(second.attemptToken()).isEqualTo(newToken);
        fails(() -> second.complete(oldToken, START.plus(LEASE)), DiagnosisPreviewException.Reason.STALE_SAVE_ATTEMPT);
        fails(() -> second.release(oldToken, START.plus(LEASE)), DiagnosisPreviewException.Reason.STALE_SAVE_ATTEMPT);
    }

    @Test void anExpiredAttemptCannotRenewUsingItsOldToken() {
        var token = UUID.randomUUID();
        var reserved = preview().reserve(FARM, USER, token, START, LEASE);
        fails(() -> reserved.reserve(FARM, USER, token, START.plus(LEASE), LEASE),
            DiagnosisPreviewException.Reason.STALE_SAVE_ATTEMPT);
    }

    @Test void newSavesAreRejectedAtTheExactPreviewDeadline() {
        var pending = preview();
        fails(() -> pending.reserve(FARM, USER, UUID.randomUUID(), pending.expiresAt(), LEASE),
            DiagnosisPreviewException.Reason.EXPIRED);
        assertThat(pending.expire(pending.expiresAt()).state()).isEqualTo(DiagnosisPreview.State.EXPIRED);
    }

    @Test void anAcceptedSaveCanFinishAfterPreviewExpiryWhileItsLeaseIsActive() {
        var pending = preview();
        var token = UUID.randomUUID();
        var reserved = pending.reserve(FARM, USER, token, pending.expiresAt().minusSeconds(1), LEASE);
        assertThat(reserved.expire(pending.expiresAt())).isSameAs(reserved);
        var saved = reserved.complete(token, pending.expiresAt().plusSeconds(1));
        assertThat(saved.state()).isEqualTo(DiagnosisPreview.State.SAVED);
        assertThat(saved.diagnosisId()).isEqualTo(pending.id());
        assertThat(saved.version()).isEqualTo(2);
    }

    @Test void staleCompletionAtLeaseBoundaryIsRejectedAndExpiryCanReclaimIt() {
        var pending = preview();
        var token = UUID.randomUUID();
        var reserved = pending.reserve(FARM, USER, token, pending.expiresAt().minusSeconds(1), LEASE);
        fails(() -> reserved.complete(token, reserved.leaseExpiresAt()), DiagnosisPreviewException.Reason.STALE_SAVE_ATTEMPT);
        var expired = reserved.expire(reserved.leaseExpiresAt());
        assertThat(expired.state()).isEqualTo(DiagnosisPreview.State.EXPIRED);
        assertThat(expired.attemptToken()).isNull();
        assertThat(expired.leaseExpiresAt()).isNull();
    }

    @Test void aFailedSaveReleasesOnlyItsOwnReservationAndCanBeRetried() {
        var token = UUID.randomUUID();
        var reserved = preview().reserve(FARM, USER, token, START, LEASE);
        var released = reserved.release(token, START.plusSeconds(1));
        assertThat(released.state()).isEqualTo(DiagnosisPreview.State.PENDING_SAVE);
        assertThat(released.version()).isEqualTo(2);
        assertThat(released.attemptToken()).isNull();
        assertThat(released.reserve(FARM, USER, UUID.randomUUID(), START.plusSeconds(2), LEASE).state())
            .isEqualTo(DiagnosisPreview.State.SAVING);
        fails(() -> released.complete(token, START.plusSeconds(2)), DiagnosisPreviewException.Reason.STALE_SAVE_ATTEMPT);
    }

    @Test void failureAfterPreviewExpiryDoesNotReopenThePreview() {
        var pending = preview();
        var token = UUID.randomUUID();
        var reserved = pending.reserve(FARM, USER, token, pending.expiresAt().minusSeconds(1), LEASE);
        var released = reserved.release(token, pending.expiresAt());
        assertThat(released.state()).isEqualTo(DiagnosisPreview.State.EXPIRED);
        fails(() -> released.reserve(FARM, USER, UUID.randomUUID(), pending.expiresAt(), LEASE),
            DiagnosisPreviewException.Reason.EXPIRED);
    }

    @Test void savedStateIsTerminalWithStableIdentityAndIdempotentSuccessfulReplay() {
        var token = UUID.randomUUID();
        var reserved = preview().reserve(FARM, USER, token, START, LEASE);
        var saved = reserved.complete(token, START.plusSeconds(1));
        assertThat(saved.complete(token, START.plus(TTL))).isSameAs(saved);
        assertThat(saved.reserve(FARM, USER, UUID.randomUUID(), START.plus(TTL), LEASE)).isSameAs(saved);
        assertThat(saved.expire(START.plus(TTL))).isSameAs(saved);
        fails(() -> saved.release(token, START.plusSeconds(2)), DiagnosisPreviewException.Reason.STALE_SAVE_ATTEMPT);
        fails(() -> saved.complete(UUID.randomUUID(), START.plusSeconds(2)), DiagnosisPreviewException.Reason.STALE_SAVE_ATTEMPT);
    }

    @Test void cleanupIsANoOpBeforeDeadlineAndOnAnAlreadyExpiredSnapshot() {
        var pending = preview();
        assertThat(pending.expire(pending.expiresAt().minusNanos(1))).isSameAs(pending);
        var expired = pending.expire(pending.expiresAt());
        assertThat(expired.expire(pending.expiresAt().plusSeconds(1))).isSameAs(expired);
        assertThat(expired.version()).isEqualTo(1);
    }

    @Test void snapshotConstructionRejectsInvalidDurationsAndImageMetadata() {
        assertThatIllegalArgumentException().isThrownBy(() -> DiagnosisPreview.create(UUID.randomUUID(), FARM,
            CATTLE, USER, RESULT, "a".repeat(64), "image/png", null, START, Duration.ZERO));
        assertThatIllegalArgumentException().isThrownBy(() -> DiagnosisPreview.create(UUID.randomUUID(), FARM,
            CATTLE, USER, RESULT, "https://untrusted/image", "image/png", null, START, TTL));
        assertThatIllegalArgumentException().isThrownBy(() -> DiagnosisPreview.create(UUID.randomUUID(), FARM,
            CATTLE, USER, RESULT, "a".repeat(64), "text/html", null, START, TTL));
        assertThatIllegalArgumentException().isThrownBy(() -> DiagnosisPreview.create(UUID.randomUUID(), FARM,
            CATTLE, USER, RESULT, "a".repeat(64), "image/png", "x".repeat(1001), START, TTL));
        assertThatIllegalArgumentException().isThrownBy(() -> preview().reserve(FARM, USER, UUID.randomUUID(),
            START, Duration.ofDays(1)));
    }
}
