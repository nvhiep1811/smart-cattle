package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.ChangeServicePlanStatusRequest;
import com.smartcattle.core_service.domain.subscription.dto.CreateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.UpdateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.repository.ServicePlanAdminRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class ServicePlanAdminService {
    private final ServicePlanAdminRepository plans;

    @Transactional(readOnly = true)
    public List<AdminServicePlanDto> list() {
        return plans.findAll();
    }

    @Transactional
    public AdminServicePlanDto createDraft(CreateServicePlanRequest request) {
        return plans.createDraft(request, actor().getId());
    }

    @Transactional
    public AdminServicePlanDto update(UUID id, UpdateServicePlanRequest request) {
        return plans.updateDraft(id, request.expectedVersion(), request.configuration(), actor().getId());
    }

    @Transactional
    public AdminServicePlanDto changeStatus(UUID id, ChangeServicePlanStatusRequest request) {
        return plans.changeStatus(id, request.expectedVersion(), request, actor().getId());
    }

    private User actor() {
        return (User) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
