package com.smartcattle.core_service.integration.ai_settings;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;

class FarmAiSourceVisibilityTest {
    @Test void javaCredentialSourcesAreVersionableButRealSecretFilesRemainIgnored() throws Exception {
        Path root = Path.of("../..").toAbsolutePath().normalize();
        String main = "services/core-service/src/main/java/com/smartcattle/core_service/integration/ai/credentials/";
        String test = "services/core-service/src/test/java/com/smartcattle/core_service/integration/ai/credentials/";
        List<String> sources = new ArrayList<>();
        for (String name : List.of("Cipher", "Configuration", "MaintenanceRunner", "Properties")) sources.add(main + "FarmAiCredential" + name + ".java");
        for (String name : List.of("Cipher", "MaintenanceRunner", "Properties", "Transport")) sources.add(test + "FarmAiCredential" + name + "Test.java");
        for (String source : sources) assertThat(Files.isRegularFile(root.resolve(source))).as(source).isTrue();
        List<String> secrets = List.of(main + "real-key.b64", test + "fixture.key", "credentials/provider.txt", ".env");
        List<String> paths = new ArrayList<>(sources); paths.addAll(secrets);
        var process = new ProcessBuilder("git", "check-ignore", "--no-index", "--stdin").directory(root.toFile()).redirectErrorStream(true).start();
        try {
            try (var input = process.getOutputStream()) { input.write((String.join("\n", paths) + "\n").getBytes(StandardCharsets.UTF_8)); }
            assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isIn(0, 1);
            String ignored = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(ignored.lines().toList()).containsExactlyInAnyOrderElementsOf(secrets);
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }
}
