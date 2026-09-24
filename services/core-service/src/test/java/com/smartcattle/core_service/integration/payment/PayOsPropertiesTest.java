package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.config.properties.PayOsProperties;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PayOsPropertiesTest {
    @Test void disabledDefaultsCanStartWithoutMerchantCredentials() {
        var properties = new PayOsProperties(false, URI.create("https://api-merchant.payos.vn"),
                "", "", "", Duration.ofSeconds(2), "payos-default", "", "");
        assertThat(properties.transportSettings().enabled()).isFalse();
        assertThat(properties.toString()).doesNotContain("secret").doesNotContain("key=");
    }

    @Test void enabledConfigurationRequiresAllCredentials() {
        assertThatThrownBy(() -> new PayOsProperties(true, URI.create("https://api-merchant.payos.vn"),
                "client", "", "checksum", Duration.ofSeconds(2), "payos-default", "", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void endpointAndChannelAreAllowlisted() {
        assertThatThrownBy(() -> new PayOsProperties(false, URI.create("https://evil.example"),
                "", "", "", Duration.ofSeconds(2), "payos-default", "", ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PayOsProperties(false, URI.create("https://api-merchant.payos.vn"),
                "", "", "", Duration.ofSeconds(2), "bad channel", "", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
