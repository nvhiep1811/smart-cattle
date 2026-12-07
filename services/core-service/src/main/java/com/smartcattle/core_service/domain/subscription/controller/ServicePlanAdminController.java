package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.ChangeServicePlanStatusRequest;
import com.smartcattle.core_service.domain.subscription.dto.RenameServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.CreateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.UpdateServicePlanPriceRequest;
import com.smartcattle.core_service.domain.subscription.dto.UpdateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.service.ServicePlanAdminService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/service-plans")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class ServicePlanAdminController {
    private final ServicePlanAdminService service;

    @GetMapping
    public ApiResponse<List<AdminServicePlanDto>> list() {
        return ApiResponse.success("Service plans retrieved", service.list());
    }

    @PostMapping
    public ResponseEntity<ApiResponse<AdminServicePlanDto>> create(@Valid @RequestBody CreateServicePlanRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Service plan draft created", service.createDraft(request)));
    }

    @PutMapping("/{id}")
    public ApiResponse<AdminServicePlanDto> update(@PathVariable UUID id,
                                                   @Valid @RequestBody UpdateServicePlanRequest request) {
        return ApiResponse.success("Service plan updated", service.update(id, request));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<AdminServicePlanDto> changeStatus(@PathVariable UUID id,
                                                         @Valid @RequestBody ChangeServicePlanStatusRequest request) {
        return ApiResponse.success("Service plan status updated", service.changeStatus(id, request));
    }

    @PatchMapping("/{id}/name")
    public ApiResponse<AdminServicePlanDto> rename(@PathVariable UUID id,
                                                   @Valid @RequestBody RenameServicePlanRequest request) {
        return ApiResponse.success("Service plan renamed", service.rename(id, request));
    }

    @PatchMapping("/{id}/price")
    public ApiResponse<AdminServicePlanDto> updatePrice(@PathVariable UUID id,
                                                        @Valid @RequestBody UpdateServicePlanPriceRequest request) {
        return ApiResponse.success("Service plan price updated", service.updatePrice(id, request));
    }
}
