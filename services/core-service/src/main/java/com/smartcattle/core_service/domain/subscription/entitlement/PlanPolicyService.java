package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.PlatformAdministratorAuthority;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PlanPolicyView;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyUpdate;
import com.smartcattle.core_service.domain.subscription.repository.ServicePlanAdminRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlanPolicyService {
    private final PlanPolicyRepository plans;
    private final EntitlementPolicyCodec codec;
    private final ServicePlanAdminRepository catalog;
    private final PlatformAdministratorAuthority administrators;

    @Transactional(readOnly = true)
    public PlanPolicyView get(UUID id) { return plans.get(id); }

    @Transactional
    public PlanPolicyView update(UUID id, PolicyUpdate request) {
        if (request == null || request.expectedVersion() < 0) throw new AppException(ErrorCode.INVALID_INPUT);
        codec.validate(request.policy());
        catalog.lockForMutation(id);
        return plans.update(id, request, administrators.lockCurrentAdministrator());
    }
}
