package com.smartcattle.core_service.integration.ai.gateway;

import org.springframework.core.env.Environment;
import java.util.EnumMap;
import java.util.Map;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;

/** Only platform secrets are supported; never accepts a key from a request or farm. */
public final class PlatformCredentialResolver {
    private static final Map<Provider, String> VARIABLES = Map.of(Provider.OPENAI, "OPENAI_API_KEY",
            Provider.ANTHROPIC, "ANTHROPIC_API_KEY", Provider.GEMINI, "GEMINI_API_KEY", Provider.DEEPSEEK, "DEEPSEEK_API_KEY");
    private final Map<Provider, String> keys = new EnumMap<>(Provider.class);
    public PlatformCredentialResolver(Environment environment) {
        VARIABLES.forEach((provider, variable) -> keys.put(provider, environment.getProperty(variable, "")));
    }
    public String resolve(Provider provider) {
        String value = keys.get(provider);
        if (value == null || value.isBlank()) throw new GatewayAttemptFailure(FailureKind.CONFIGURATION, AiFailureEvidence.NO_DISPATCH);
        return value;
    }
    @Override public String toString() { return "PlatformCredentialResolver[redacted]"; }
}
