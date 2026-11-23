package com.smartcattle.core_service.integration.ai.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import org.junit.jupiter.api.Test;

class OpenAiEndpointOverrideTest {
    @Test void noOverrideKeepsTheProviderEndpoints() {
        assertThat(OpenAiEndpointOverride.endpoints(null)).isNull();
        assertThat(OpenAiEndpointOverride.endpoints("  ")).isNull();
    }

    @Test void anAllowedRelayReplacesOnlyTheOpenAiEndpoint() {
        var endpoints = OpenAiEndpointOverride.endpoints("https://coarena.ai/api/v1/");
        assertThat(endpoints.get(Provider.OPENAI)).isEqualTo("https://coarena.ai/api/v1");
        assertThat(endpoints.get(Provider.ANTHROPIC)).isEqualTo("https://api.anthropic.com");
        assertThat(endpoints.get(Provider.GEMINI)).isEqualTo("https://generativelanguage.googleapis.com");
        assertThat(endpoints.get(Provider.DEEPSEEK)).isEqualTo("https://api.deepseek.com");
    }

    @Test void anythingButAnHttpsAllowlistedHostIsRefusedAtStartup() {
        for (String bad : new String[]{"http://coarena.ai/api/v1", "https://evil.example/api/v1", "https://coarena.ai.evil.example/v1",
                "https://user@coarena.ai/api/v1", "https://coarena.ai:8443/api/v1", "https://coarena.ai/api/v1?x=1", "not a url"}) {
            assertThatThrownBy(() -> OpenAiEndpointOverride.endpoints(bad)).as(bad).isInstanceOf(IllegalStateException.class);
        }
    }
}
