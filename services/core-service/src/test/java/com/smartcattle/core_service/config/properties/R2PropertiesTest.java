package com.smartcattle.core_service.config.properties;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class R2PropertiesTest {
    @Test
    void acceptsAConfiguredHttpsR2OriginWithoutExposingCredentials() {
        var properties = new R2Properties(
            "https://account.r2.cloudflarestorage.com", "access-key", "secret-key", "smartcattle-images");

        assertThat(properties.configured()).isTrue();
        assertThat(properties.endpointUri().getScheme()).isEqualTo("https");
        assertThat(properties.toString()).doesNotContain("access-key", "secret-key");
    }

    @Test
    void treatsMissingR2ValuesAsAnUnavailableOptionalAdapter() {
        var properties = new R2Properties("", "", "", "");

        assertThat(properties.configured()).isFalse();
    }

    @Test
    void rejectsAnEndpointThatIsNotAnHttpsOrigin() {
        assertThatIllegalArgumentException().isThrownBy(() -> new R2Properties(
            "http://account.r2.cloudflarestorage.com", "access-key", "secret-key", "smartcattle-images"));
        assertThatIllegalArgumentException().isThrownBy(() -> new R2Properties(
            "https://account.r2.cloudflarestorage.com/path", "access-key", "secret-key", "smartcattle-images"));
    }
}
