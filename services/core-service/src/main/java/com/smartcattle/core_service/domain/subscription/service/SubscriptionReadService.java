package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.subscription.dto.ActiveSubscriptionDto;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionReadRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionReadService {
    private final TenantAccessPolicy access;
    private final SubscriptionReadRepository repository;

    @Transactional(readOnly = true)
    public ActiveSubscriptionDto active(UUID farmId) {
        access.require(farmId, true);
        return repository.findActive(farmId, Instant.now()).orElse(null);
    }
}
