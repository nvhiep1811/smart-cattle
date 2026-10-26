package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.KeyStatus;
import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.SecretMaterial;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** The only secret handoff is to integration-side model construction. */
public final class AiCredentialResolver {
    private final PlatformCredentialResolver platform;
    private final FarmAiRepository repository;
    private final AiInvocationCoordinator coordinator;
    private final FarmAiCredentialCipher cipher;
    public AiCredentialResolver(PlatformCredentialResolver platform, FarmAiRepository repository,
                                AiInvocationCoordinator coordinator, FarmAiCredentialCipher cipher) {
        this.platform = platform; this.repository = repository; this.coordinator = coordinator; this.cipher = cipher;
    }
    public void requireAllowed(AiInvocationContext context, CredentialRef ref) {
        if (context == null || !context.farmId().equals(ref.farmId())) throw new AppException(ErrorCode.FORBIDDEN);
        if (ref.source() == CredentialSource.PLATFORM) {
            if (context.mode() != Mode.PLATFORM && !(context.mode() == Mode.HYBRID && context.platformFallbackConsent())) throw new AppException(ErrorCode.FORBIDDEN);
            coordinator.requireCurrent(context, null);
        } else coordinator.requireCurrent(context, new CredentialBinding(ref.farmId(), ref.provider(), ref.credentialId(), ref.revision()));
    }
    public SecretMaterial requireSecret(AiInvocationContext context, CredentialRef ref) {
        requireAllowed(context, ref);
        if (ref.source() == CredentialSource.PLATFORM) return new SecretMaterial(platform.resolve(ref.provider()));
        var key = repository.key(context.farmId(), ref.provider()).orElseThrow(() -> new AppException(ErrorCode.CONFLICT));
        if (key.status() != KeyStatus.CONFIGURED || !key.id().equals(ref.credentialId()) || key.revision() != ref.revision()) throw new AppException(ErrorCode.CONFLICT);
        try { return cipher.decrypt(key.binding(), key.envelope()); }
        catch (IllegalStateException unavailable) { throw new GatewayAttemptFailure(FailureKind.CONFIGURATION, AiFailureEvidence.NO_DISPATCH); }
    }
    @Override public String toString() { return "AiCredentialResolver[redacted]"; }
}
