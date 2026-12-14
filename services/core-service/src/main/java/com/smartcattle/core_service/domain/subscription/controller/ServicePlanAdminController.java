package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanWithFormulaDto;
import com.smartcattle.core_service.domain.subscription.dto.PlanFormulaRequests;
import com.smartcattle.core_service.domain.subscription.dto.ChangeServicePlanStatusRequest;
import com.smartcattle.core_service.domain.subscription.dto.RenameServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.CreateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.PreviewFixedPricingRequest;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.PreviewFixedPricingResponse;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.UpdateFixedPricingRequest;
import com.smartcattle.core_service.domain.subscription.dto.InvalidPlanFields;
import com.smartcattle.core_service.domain.subscription.dto.UpdateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.service.ServicePlanAdminService;
import com.smartcattle.core_service.domain.subscription.service.ServicePlanFixedAdminService;
import com.smartcattle.core_service.domain.subscription.pricing.PlanQuote;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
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
    private final ServicePlanFixedAdminService fixedService;

    @ExceptionHandler(InvalidPlanFields.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> invalidPlan(InvalidPlanFields ex) {
        return ResponseEntity.badRequest().body(ApiResponse.<Map<String, String>>builder()
                .success(false).code(ErrorCode.INVALID_INPUT.getCode())
                .message(ErrorCode.INVALID_INPUT.getDefaultMessage()).data(ex.fields()).build());
    }

    @GetMapping
    public ApiResponse<List<AdminServicePlanWithFormulaDto>> list() {
        return ApiResponse.success("Service plans retrieved", service.list());
    }

    @PutMapping("/{id}/formula")
    public ApiResponse<AdminServicePlanWithFormulaDto> updateFormula(
            @PathVariable UUID id, @Valid @RequestBody PlanFormulaRequests.Update request) {
        return ApiResponse.success("Service plan formula updated", service.updateFormula(id, request));
    }

    @PostMapping("/formula/preview")
    public ApiResponse<PlanQuote> previewFormula(@Valid @RequestBody PlanFormulaRequests.Preview request) {
        return ApiResponse.success("Service plan formula calculated", service.previewFormula(request));
    }

    @PutMapping("/{id}/fixed-pricing")
    public ApiResponse<AdminServicePlanWithFormulaDto> updateFixedPricing(
            @PathVariable UUID id, @Valid @RequestBody UpdateFixedPricingRequest request) {
        return ApiResponse.success("Service plan fixed pricing updated", fixedService.updateFixedPricing(id, request));
    }

    @PostMapping("/fixed-pricing/preview")
    public ApiResponse<PreviewFixedPricingResponse> previewFixedPricing(
            @Valid @RequestBody PreviewFixedPricingRequest request) {
        return ApiResponse.success("Service plan fixed pricing calculated", fixedService.previewFixedPricing(request));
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
}
