package com.smartcattle.core_service.integration.ai.gateway;

import java.util.List;
import java.util.Map;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** Test-only access to the package-private SDK endpoint seam; never accepts an external host or real key. */
public final class LoopbackGeminiModels {
    private LoopbackGeminiModels() { }

    public static SpringAiProviderModels create(Route route, int port) {
        if (route.provider() != Provider.GEMINI || port < 1 || port > 65535) {
            throw new IllegalArgumentException("Invalid loopback Gemini fixture");
        }
        return new SpringAiProviderModels(provider -> "fixture-only-key", List.of(route),
                Map.of(Provider.GEMINI, "http://127.0.0.1:" + port));
    }
}
