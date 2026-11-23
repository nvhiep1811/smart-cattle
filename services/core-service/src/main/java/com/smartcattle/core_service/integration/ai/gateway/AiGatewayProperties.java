package com.smartcattle.core_service.integration.ai.gateway;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

@Getter @Setter
@ConfigurationProperties("app.ai.gateway")
@ConditionalOnProperty(name = "app.ai.gateway.enabled", havingValue = "true")
public class AiGatewayProperties {
    private boolean enabled;
    private boolean failoverEnabled;
    private Duration overallTimeout = Duration.ofSeconds(12);
    /** Dev only: an allowlisted OpenAI-compatible relay (see OpenAiEndpointOverride); blank keeps api.openai.com. */
    private String openaiBaseUrl;
    private Map<Capability, List<Route>> routes = new EnumMap<>(Capability.class);
    public void validate(PlatformCredentialResolver credentials) {
        validate(credentials, true);
    }
    public void validate(PlatformCredentialResolver credentials, boolean requirePlatformKeys) {
        if (!enabled) return;
        if (overallTimeout == null || overallTimeout.isNegative() || overallTimeout.isZero()
                || overallTimeout.compareTo(Duration.ofSeconds(60)) > 0) throw new IllegalArgumentException("Invalid AI gateway timeout");
        for (Capability capability : Capability.values()) {
            List<Route> entries = routes.get(capability);
            if (entries == null || entries.isEmpty() || entries.size() > 4
                    || entries.stream().map(Route::provider).distinct().count() != entries.size()) {
                throw new IllegalArgumentException("Every AI capability requires bounded, unique provider routes");
            }
            if (requirePlatformKeys) for (Route route : entries) credentials.resolve(route.provider());
        }
    }
}
