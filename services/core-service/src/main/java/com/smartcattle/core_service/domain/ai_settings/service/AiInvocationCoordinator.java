package com.smartcattle.core_service.domain.ai_settings.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.KeyStatus;
import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialProperties;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service @RequiredArgsConstructor
public class AiInvocationCoordinator {
    private final FarmAiRepository repository;
    private final FarmAiCredentialProperties properties;
    private final Environment environment;
    private void available(Mode mode) {
        if (properties.getMaintenance() != FarmAiCredentialProperties.Maintenance.NONE
                || mode != Mode.PLATFORM && (!properties.isEnabled() || !environment.getProperty("app.ai.gateway.enabled", Boolean.class, false))
                || mode == Mode.HYBRID && !properties.isHybridEnabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
    }
    @Transactional(readOnly = true)
    public AiInvocationContext begin(UUID farmId, UUID actorId) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || !(authentication.getPrincipal() instanceof User user)
                || !actorId.equals(user.getId())) throw new AppException(ErrorCode.FORBIDDEN);
        var rights = repository.currentAuthority(farmId, actorId, false);
        if (rights.tokenVersion() != user.getTokenVersion()) throw new AppException(ErrorCode.FORBIDDEN);
        var policy = repository.policy(farmId); available(policy.mode());
        return new AiInvocationContext(farmId, actorId, rights.tokenVersion(), rights.role(), policy.mode(), policy.revision(),
                policy.platformFallbackConsent(), policy.mode() == Mode.PLATFORM ? Map.of() : repository.bindings(farmId));
    }
    @Transactional(readOnly = true)
    public void requireCurrent(AiInvocationContext context, CredentialBinding binding) {
        if (context == null) throw new AppException(ErrorCode.FORBIDDEN);
        var rights = repository.currentAuthority(context.farmId(), context.actorId(), false);
        if (rights.tokenVersion() != context.userTokenVersion() || rights.role() != context.role()) throw new AppException(ErrorCode.FORBIDDEN);
        var current = repository.policy(context.farmId()); available(current.mode());
        if (current.revision() != context.policyRevision() || current.mode() != context.mode()
                || current.platformFallbackConsent() != context.platformFallbackConsent()) throw new AppException(ErrorCode.CONFLICT);
        if (binding != null) {
            if (!binding.equals(context.credentialBindings().get(binding.provider()))) throw new AppException(ErrorCode.FORBIDDEN);
            var key = repository.key(context.farmId(), binding.provider()).orElseThrow(() -> new AppException(ErrorCode.CONFLICT));
            if (key.status() != KeyStatus.CONFIGURED || !key.binding().equals(binding)) throw new AppException(ErrorCode.CONFLICT);
        }
    }
    /** Called inside the existing quota completion transaction, before its farm/bucket/operation locks. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForCompletion(AiInvocationContext context) {
        if (context == null) throw new AppException(ErrorCode.FORBIDDEN);
        repository.lockAuthority(context.farmId(), context.actorId());
        requireCurrent(context, null);
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void fenceCompletion(AiInvocationContext context) {
        requireCurrent(context, null);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { requireCurrent(context, null); }
        });
    }
}
