package com.smartcattle.core_service.integration.attachment;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AttachmentParserEnvironmentTest {
    private static final Path RUNTIME = Path.of(System.getProperty("java.home"));

    @Test void permitsOnlyMinimalEnvironmentAndExactJdkGeneratedLibraryPath() {
        assertThat(AttachmentParserFixtureMain.cleanEnvironment(Map.of("TEMP", "owned", "TMP", "owned"), RUNTIME)).isTrue();
        String generated = RUNTIME.resolve("lib/server") + File.pathSeparator + RUNTIME.resolve("lib")
                + File.pathSeparator + RUNTIME.resolve("../lib");
        assertThat(AttachmentParserFixtureMain.cleanEnvironment(Map.of("LD_LIBRARY_PATH", generated), RUNTIME)).isTrue();
    }

    @Test void rejectsApplicationCredentialsAndUntrustedOrCaseVariedLibraryOverrides() {
        for (Map<String, String> inherited : List.of(Map.of("RESEND_API_KEY", "synthetic"),
                Map.of("LD_LIBRARY_PATH", "untrusted-library"), Map.of("ld_library_path", "untrusted-library"))) {
            assertThat(AttachmentParserFixtureMain.cleanEnvironment(inherited, RUNTIME)).isFalse();
        }
    }
}
