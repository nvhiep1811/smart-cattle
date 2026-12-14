package com.smartcattle.core_service.config.properties;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WebAuthnPropertiesTest {

    @Test
    void singleOriginStillWorks() {
        assertThat(WebAuthnProperties.parseOrigins("https://app.example.test"))
                .containsExactly("https://app.example.test");
    }

    @Test
    void readsCommaSeparatedOriginsForOwnerAndAdminPortals() {
        assertThat(WebAuthnProperties.parseOrigins(" https://app.example.test , https://admin.example.test ,"))
                .containsExactly("https://app.example.test", "https://admin.example.test");
    }

    @Test
    void blankMeansNoOrigin() {
        assertThat(WebAuthnProperties.parseOrigins("  ")).isEmpty();
        assertThat(WebAuthnProperties.parseOrigins(null)).isEmpty();
    }

    @Test
    void recordExposesParsedOrigins() {
        var rp = new WebAuthnProperties.Rp("example.test", "SmartCattle",
                "https://app.example.test,https://admin.example.test");
        assertThat(rp.origins()).containsExactly("https://app.example.test", "https://admin.example.test");
    }
}
