package com.smartcattle.core_service.integration.ai;

import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises the real runner but replaces Docker with a fail-fast in-process canary. */
@EnabledOnOs(OS.WINDOWS)
class AiProviderRunnerIsolationTest {
    @ParameterizedTest
    @ValueSource(strings = {"SPRING_DATA_REDIS_URL", "SPRING_APPLICATION_JSON"})
    void inheritedRoutingOverrideIsRejectedBeforeAnyDockerOrProviderAccess(String variable) throws Exception {
        Path script = Path.of("scripts/test-ai-provider-e2e.ps1").toAbsolutePath();
        String command = "$ErrorActionPreference='Stop'; function global:docker { throw 'UNEXPECTED_DOCKER_ACCESS' }; "
                + "$env:" + variable + "='canary-secret-not-for-output'; & '"
                + script.toString().replace("'", "''") + "' -Live";
        Process child = new ProcessBuilder("pwsh", "-NoProfile", "-Command", command).redirectErrorStream(true).start();
        try {
            assertThat(child.waitFor(Duration.ofSeconds(30).toMillis(), TimeUnit.MILLISECONDS)).isTrue();
            String output = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(child.exitValue()).isNotZero();
            assertThat(output).contains("Inherited routing overrides are not allowed");
            assertThat(output).doesNotContain("UNEXPECTED_DOCKER_ACCESS", "canary-secret-not-for-output");
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }
}
