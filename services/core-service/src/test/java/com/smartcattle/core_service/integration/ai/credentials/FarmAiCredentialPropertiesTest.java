package com.smartcattle.core_service.integration.ai.credentials;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class FarmAiCredentialPropertiesTest {
    @TempDir Path directory;
    @Test void disabledPropertiesRequireNoWrappingSecretAndRemainRedacted() {
        var properties = new FarmAiCredentialProperties();
        assertThat(properties.isEnabled()).isFalse();
        assertThat(properties.isHybridEnabled()).isFalse();
        assertThat(properties.loadCipher().available()).isFalse();
        assertThat(properties.toString()).doesNotContain(directory.toString());
    }
    @Test void enabledPropertiesRequireValidProtectedFileAndActiveKey() throws Exception {
        Path file = directory.resolve("wrapping-key.txt");
        Files.writeString(file, Base64.getEncoder().encodeToString(new byte[32]));
        var properties = new FarmAiCredentialProperties();
        properties.setEnabled(true); properties.setActiveKeyId("current");
        properties.setKeyFiles(Map.of("current", file.toString()));
        assertThat(properties.loadCipher().available()).isTrue();
        assertThat(properties.toString()).doesNotContain(file.toString());
        for (String bad : new String[]{"not-base64", "x".repeat(4097), Base64.getEncoder().encodeToString(new byte[16])}) {
            Files.writeString(file, bad);
            assertThatThrownBy(properties::loadCipher).hasMessage("Invalid AI credential keyring").hasNoCause();
        }
    }
    @Test void hybridCannotBeEnabledWithoutCredentialFeature() {
        var properties = new FarmAiCredentialProperties(); properties.setHybridEnabled(true);
        assertThatThrownBy(properties::loadCipher).hasMessage("Invalid AI credential keyring");
    }
}
