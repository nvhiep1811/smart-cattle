package com.smartcattle.core_service.domain.ai_settings.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.*;
import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialProperties;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import java.util.Arrays;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @RequiredArgsConstructor
public class FarmAiSettingsService {
    private final TenantAccessPolicy access;
    private final FarmAiRepository repository;
    private final FarmAiCredentialCipher cipher;
    private final FarmAiCredentialProperties properties;
    private UUID owner(UUID farm, boolean lock) {
        access.require(farm, true);
        User user = (User) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (lock) repository.lockAuthority(farm, user.getId());
        if (repository.authority(farm, user.getId(), true) != user.getTokenVersion()) throw new AppException(ErrorCode.FORBIDDEN);
        return user.getId();
    }
    private Settings settings(UUID farm) {
        Policy policy = repository.policy(farm);
        return new Settings(policy.mode(), policy.revision(), policy.platformFallbackConsent(), Arrays.asList(Provider.values()),
                repository.keys(farm).stream().map(FarmAiRepository.StoredCredential::metadata).toList());
    }
    @Transactional(readOnly = true)
    public Settings get(UUID farmId) { owner(farmId, false); return settings(farmId); }
    @Transactional
    public Settings change(UUID farmId, PolicyChange change) {
        UUID actor = owner(farmId, true);
        if (change == null || change.mode() == null || change.expectedRevision() < 0 ||
                (change.mode() == Mode.HYBRID) != change.platformFallbackConsent()) throw new AppException(ErrorCode.INVALID_INPUT);
        Policy before = repository.policy(farmId);
        if (before.revision() != change.expectedRevision()) throw new AppException(ErrorCode.CONFLICT);
        if (change.mode() != Mode.PLATFORM && (!properties.isEnabled() || !cipher.available())) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        if (change.mode() == Mode.HYBRID && !properties.isHybridEnabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        repository.changePolicy(farmId, actor, change.mode(), change.platformFallbackConsent());
        repository.event(farmId, actor, "POLICY_CHANGED", null, null, before.revision() + 1);
        return settings(farmId);
    }
    @Transactional
    public CredentialMetadata saveKey(UUID farmId, Provider provider, KeyChange change) {
        UUID actor = owner(farmId, true);
        if (provider == null || change == null || change.expectedRevision() < 0) throw new AppException(ErrorCode.INVALID_INPUT);
        try { FarmAiCredentialCipher.requireValidSecret(change.key()); }
        catch (IllegalArgumentException invalid) { throw new AppException(ErrorCode.INVALID_INPUT); }
        if (!properties.isEnabled() || !cipher.available()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        var old = repository.key(farmId, provider);
        long revision = old.map(FarmAiRepository.StoredCredential::revision).orElse(0L);
        if (revision != change.expectedRevision()) throw new AppException(ErrorCode.CONFLICT);
        var binding = new CredentialBinding(farmId, provider, old.map(FarmAiRepository.StoredCredential::id).orElseGet(UUID::randomUUID), revision + 1);
        repository.save(binding, cipher.encrypt(binding, change.key()), actor);
        repository.touchPolicy(farmId, actor);
        repository.event(farmId, actor, "KEY_SAVED", provider, binding.credentialId(), binding.credentialRevision());
        return repository.key(farmId, provider).orElseThrow().metadata();
    }
    @Transactional
    public CredentialMetadata revokeKey(UUID farmId, Provider provider, long expectedRevision) {
        UUID actor = owner(farmId, true);
        if (provider == null || expectedRevision < 0) throw new AppException(ErrorCode.INVALID_INPUT);
        var key = repository.key(farmId, provider).orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
        if (key.status() == KeyStatus.REVOKED && (expectedRevision == key.revision() || expectedRevision == key.revision() - 1)) return key.metadata();
        if (key.revision() != expectedRevision) throw new AppException(ErrorCode.CONFLICT);
        repository.revoke(key, actor); repository.touchPolicy(farmId, actor);
        repository.event(farmId, actor, "KEY_REVOKED", provider, key.id(), key.revision() + 1);
        return repository.key(farmId, provider).orElseThrow().metadata();
    }
}
