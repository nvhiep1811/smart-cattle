package com.smartcattle.core_service.integration.ai.credentials;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import static org.assertj.core.api.Assertions.assertThat;

class FarmAiCredentialTransportTest {
    @TempDir Path directory;
    @Test void forwardedTransportCannotMakeAnUntrustedHttpRequestLookSecure() throws Exception {
        Path key = directory.resolve("wrapping-key.txt");
        Files.writeString(key, Base64.getEncoder().encodeToString(new byte[32]));
        for (String strategy : new String[]{"framework", "native"}) {
            new ApplicationContextRunner().withUserConfiguration(FarmAiCredentialConfiguration.class)
                    .withPropertyValues("app.ai.credentials.enabled=true", "app.ai.credentials.active-key-id=current",
                            "app.ai.credentials.key-files.current=" + key, "server.forward-headers-strategy=" + strategy)
                    .run(application -> assertThat(application).hasFailed());
        }
    }
}
