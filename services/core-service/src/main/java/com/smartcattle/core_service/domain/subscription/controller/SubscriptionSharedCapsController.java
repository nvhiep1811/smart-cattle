package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.SharedCapsDto;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.UpdateSharedCapsRequest;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionSharedCapsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/subscription-shared-caps")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class SubscriptionSharedCapsController {
    private final SubscriptionSharedCapsService service;

    @GetMapping
    public ApiResponse<SharedCapsDto> get() {
        return ApiResponse.success("Shared operational caps retrieved", service.getForAdmin());
    }

    @PutMapping
    public ApiResponse<SharedCapsDto> update(@Valid @RequestBody UpdateSharedCapsRequest request) {
        return ApiResponse.success("Shared operational caps updated", service.update(request));
    }
}
