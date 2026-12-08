package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.auth.api.PlatformAdministratorAuthority;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanWithFormulaDto;
import com.smartcattle.core_service.domain.subscription.dto.PlanFormulaRequests;
import com.smartcattle.core_service.domain.subscription.dto.ChangeServicePlanStatusRequest;
import com.smartcattle.core_service.domain.subscription.dto.RenameServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.CreateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.UpdateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.repository.ServicePlanAdminRepository;
import com.smartcattle.core_service.domain.subscription.pricing.PlanQuote;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class ServicePlanAdminService {
    private final ServicePlanAdminRepository plans;
    private final PlatformAdministratorAuthority administrators;

    @Transactional(readOnly = true)
    public List<AdminServicePlanWithFormulaDto> list() {
        return plans.findAll();
    }

    @Transactional
    public AdminServicePlanWithFormulaDto updateFormula(UUID id, PlanFormulaRequests.Update request) {
        plans.lockForMutation(id);
        return plans.updateFormula(id, request.expectedRevision(), request.formula().toFormula(),
                administrators.lockCurrentAdministrator());
    }

    public PlanQuote previewFormula(PlanFormulaRequests.Preview request) {
        return request.formula().toFormula().quote(request.cows());
    }

    @Transactional
    public AdminServicePlanDto createDraft(CreateServicePlanRequest request) {
        return plans.createDraft(request, administrators.lockCurrentAdministrator());
    }

    @Transactional
    public AdminServicePlanDto update(UUID id, UpdateServicePlanRequest request) {
        plans.lockForMutation(id);
        return plans.updateDraft(id, request.expectedVersion(), request.configuration(), administrators.lockCurrentAdministrator());
    }

    @Transactional
    public AdminServicePlanDto changeStatus(UUID id, ChangeServicePlanStatusRequest request) {
        plans.lockForMutation(id);
        return plans.changeStatus(id, request.expectedVersion(), request, administrators.lockCurrentAdministrator());
    }

    @Transactional
    public AdminServicePlanDto rename(UUID id, RenameServicePlanRequest request) {
        plans.lockForMutation(id);
        return plans.rename(id, request.expectedVersion(), request.name().strip(), administrators.lockCurrentAdministrator());
    }
}
