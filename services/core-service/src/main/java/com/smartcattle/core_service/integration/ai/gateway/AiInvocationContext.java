package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Server-created snapshot, never an API/model argument or a credential-bearing prompt. */
public record AiInvocationContext(UUID farmId, UUID actorId, long userTokenVersion, FarmRole role,
                                  Mode mode, long policyRevision, boolean platformFallbackConsent,
                                  Map<Provider, CredentialBinding> credentialBindings) {
    public AiInvocationContext {
        Objects.requireNonNull(farmId); Objects.requireNonNull(actorId); Objects.requireNonNull(role); Objects.requireNonNull(mode);
        credentialBindings = Map.copyOf(credentialBindings);
        if (userTokenVersion < 0 || policyRevision < 0 || (mode == Mode.HYBRID) != platformFallbackConsent
                || (mode == Mode.PLATFORM && !credentialBindings.isEmpty())
                || credentialBindings.entrySet().stream().anyMatch(entry -> entry.getKey() != entry.getValue().provider()
                || !farmId.equals(entry.getValue().farmId()))) throw new IllegalArgumentException("Invalid AI invocation context");
    }
    public void requireLegacyAllowed() { if (mode != Mode.PLATFORM) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
    @Override public String toString() { return "AiInvocationContext[mode=" + mode + ", redacted]"; }
}
