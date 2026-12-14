package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.auth.api.PlatformAdministratorAuthority;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.SharedCapsDto;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.UpdateSharedCapsRequest;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionSharedCapsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionSharedCapsService {
    private final SubscriptionSharedCapsRepository repository;
    private final PlatformAdministratorAuthority administrators;

    @Transactional(readOnly = true)
    public SharedCapsDto currentCaps() {
        return repository.getCurrent();
    }

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional(readOnly = true)
    public SharedCapsDto getForAdmin() {
        return repository.getCurrent();
    }

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public SharedCapsDto update(UpdateSharedCapsRequest request) {
        repository.lockCurrent();
        return repository.update(request, administrators.lockCurrentAdministrator());
    }
}
