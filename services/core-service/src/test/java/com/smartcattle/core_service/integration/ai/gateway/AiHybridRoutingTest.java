package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.EnumMap;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.*;

class AiHybridRoutingTest {
    private final Route route = new Route(Provider.OPENAI, "fixture-model", Duration.ofSeconds(1), 4);
    private final GenerationRequest request = new GenerationRequest(Capability.INTENT, "system", "question", null, List.of());
    static AiInvocationContext context(Mode mode) {
        UUID farm = UUID.randomUUID();
        return new AiInvocationContext(farm, UUID.randomUUID(), 0, FarmRole.FARM_OWNER, mode, 1, mode == Mode.HYBRID,
                Map.of(Provider.OPENAI, new CredentialBinding(farm, Provider.OPENAI, UUID.randomUUID(), 1)));
    }
    @Test void byokNeverPlansPlatformAndHybridPreservesBothSourcesOnSameProvider() {
        var planner = new AiRoutePlan(Map.of(Capability.INTENT, List.of(route)));
        assertThat(planner.plan(context(Mode.BYOK), Capability.INTENT)).extracting(a -> a.credential().source()).containsExactly(CredentialSource.FARM);
        assertThat(planner.plan(context(Mode.HYBRID), Capability.INTENT)).extracting(a -> a.credential().source()).containsExactly(CredentialSource.FARM, CredentialSource.PLATFORM);
        var routes = List.of(route, new Route(Provider.GEMINI, "fixture-model", Duration.ofSeconds(1), 4),
                new Route(Provider.ANTHROPIC, "fixture-model", Duration.ofSeconds(1), 4), new Route(Provider.DEEPSEEK, "fixture-model", Duration.ofSeconds(1), 4));
        var base = context(Mode.HYBRID);
        var bindings = new EnumMap<Provider, CredentialBinding>(Provider.class);
        for (Provider p : Provider.values()) bindings.put(p, new CredentialBinding(base.farmId(), p, UUID.randomUUID(), 1));
        var all = new AiInvocationContext(base.farmId(), base.actorId(), 0, base.role(), base.mode(), 1, true, bindings);
        assertThat(new AiRoutePlan(Map.of(Capability.INTENT, routes)).plan(all, Capability.INTENT)).hasSize(4);
    }
    @Test void transientFarmFailureMayUseConsentedPlatformWithoutErasingUnknownEvidence() {
        var calls = new ArrayList<CredentialSource>();
        ProviderCall provider = contextual(calls, FailureKind.TIMEOUT);
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)), Duration.ofSeconds(2), true, provider, AiAttemptObserver.noop())) {
            assertThat(gateway.generate(context(Mode.HYBRID), request, GenerationOutput::text)).isEqualTo("ok");
            assertThat(calls).containsExactly(CredentialSource.FARM, CredentialSource.PLATFORM);
        }
        calls.clear();
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)), Duration.ofSeconds(2), true, provider, AiAttemptObserver.noop())) {
            assertThatThrownBy(() -> gateway.generate(context(Mode.BYOK), request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, error -> assertThat(error.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN));
            assertThat(calls).containsExactly(CredentialSource.FARM);
        }
    }
    @Test void wrongFarmKeyNeverFallsBackEvenWithConsentAndOperatorCanDisableFailover() {
        var calls = new ArrayList<CredentialSource>();
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)), Duration.ofSeconds(2), true, contextual(calls, FailureKind.AUTHENTICATION), AiAttemptObserver.noop())) {
            assertThatThrownBy(() -> gateway.generate(context(Mode.HYBRID), request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
            assertThat(calls).containsExactly(CredentialSource.FARM);
        }
        calls.clear();
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)), Duration.ofSeconds(2), false, contextual(calls, FailureKind.SERVER), AiAttemptObserver.noop())) {
            assertThatThrownBy(() -> gateway.generate(context(Mode.HYBRID), request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
            assertThat(calls).containsExactly(CredentialSource.FARM);
        }
    }
    private ProviderCall contextual(List<CredentialSource> calls, FailureKind kind) {
        return new ProviderCall() {
            @Override public GenerationOutput call(Route r, GenerationRequest input) { throw new AssertionError("Unscoped dispatch"); }
            @Override public PreparedCall prepare(AiInvocationContext context, AiRoutePlan.Attempt attempt, GenerationRequest input) {
                return new PreparedCall() {
                    @Override public GenerationOutput call() {
                        calls.add(attempt.credential().source());
                        if (attempt.credential().source() == CredentialSource.FARM)
                            throw new GatewayAttemptFailure(kind, kind == FailureKind.TIMEOUT ? AiFailureEvidence.UNKNOWN : AiFailureEvidence.COMPLETE_NO_RESULT);
                        return new GenerationOutput("ok", List.of(), null, null);
                    }
                };
            }
        };
    }
    @Test void attemptCannotSendCredentialToADifferentProvider() {
        var context = context(Mode.BYOK);
        var reference = new AiRoutePlan(Map.of(Capability.INTENT, List.of(route))).plan(context, Capability.INTENT).getFirst().credential();
        assertThatThrownBy(() -> new AiRoutePlan.Attempt(new Route(Provider.GEMINI, "fixture-model", Duration.ofSeconds(1), 4), reference))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
