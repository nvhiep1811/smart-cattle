package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import java.net.URI;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/**
 * Dev-only operator override of the OpenAI-compatible endpoint (app.ai.gateway.openai-base-url), for an allowlisted
 * relay such as CoArena. Never bound to user or farm input; anything but https on an allowlisted host stops startup,
 * so a changed setting cannot send prompts and keys elsewhere. The other providers keep their own endpoints.
 */
final class OpenAiEndpointOverride {
    static final Set<String> ALLOWED_HOSTS = Set.of("coarena.ai");

    private OpenAiEndpointOverride() { }

    /** Every provider's endpoint with OpenAI's replaced, or null when no override is set. */
    static Map<Provider, String> endpoints(String raw) {
        if (raw == null || raw.isBlank()) return null;
        URI uri;
        try { uri = new URI(raw.trim()); }
        catch (Exception invalid) { throw refused(); }
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || !ALLOWED_HOSTS.contains(uri.getHost())
                || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                || uri.getQuery() != null || uri.getFragment() != null) throw refused();
        String base = uri.toString().replaceAll("/+$", "");
        var endpoints = new EnumMap<Provider, String>(SpringAiProviderModels.ENDPOINTS);
        endpoints.put(Provider.OPENAI, base);
        return Map.copyOf(endpoints);
    }

    private static IllegalStateException refused() {
        return new IllegalStateException("app.ai.gateway.openai-base-url must be https on an allowlisted host");
    }
}
