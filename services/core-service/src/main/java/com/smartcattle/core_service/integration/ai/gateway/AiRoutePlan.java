package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** One bounded source-aware plan; never selects a payer from model/user input. */
public final class AiRoutePlan {
    public record Attempt(Route route, CredentialRef credential) {
        public Attempt {
            Objects.requireNonNull(route); Objects.requireNonNull(credential);
            if (route.provider() != credential.provider()) throw new IllegalArgumentException("Credential provider mismatch");
        }
    }
    private final Map<Capability, List<Route>> routes = new EnumMap<>(Capability.class);
    public AiRoutePlan(Map<Capability, List<Route>> routes) { routes.forEach((cap, values) -> this.routes.put(cap, List.copyOf(values))); }
    public List<Attempt> plan(AiInvocationContext context, Capability capability) {
        var selected = routes.get(capability);
        if (selected == null || selected.isEmpty()) throw new GatewayAttemptFailure(FailureKind.CONFIGURATION, AiFailureEvidence.NO_DISPATCH);
        var result = new ArrayList<Attempt>();
        if (context == null || context.mode() == Mode.PLATFORM) {
            for (Route route : selected) result.add(platform(context, route));
        } else {
            if (!context.credentialBindings().containsKey(selected.getFirst().provider())) throw new GatewayAttemptFailure(FailureKind.CONFIGURATION, AiFailureEvidence.NO_DISPATCH);
            int farmLimit = context.mode() == Mode.HYBRID ? 3 : 4;
            for (Route route : selected) {
                var binding = context.credentialBindings().get(route.provider());
                if (binding != null && result.size() < farmLimit) result.add(new Attempt(route,
                        new CredentialRef(CredentialSource.FARM, context.farmId(), route.provider(), binding.credentialId(), binding.credentialRevision())));
            }
            if (context.mode() == Mode.HYBRID && context.platformFallbackConsent()) {
                for (Route route : selected) { if (result.size() == 4) break; result.add(platform(context, route)); }
            }
        }
        return List.copyOf(result);
    }
    private Attempt platform(AiInvocationContext context, Route route) {
        return new Attempt(route, new CredentialRef(CredentialSource.PLATFORM, context == null ? null : context.farmId(), route.provider(), null, 0));
    }
}
