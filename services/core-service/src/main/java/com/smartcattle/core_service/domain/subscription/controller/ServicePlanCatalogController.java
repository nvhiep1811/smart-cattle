package com.smartcattle.core_service.domain.subscription.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.subscription.dto.CatalogServicePlanDto;
import com.smartcattle.core_service.domain.subscription.service.ServicePlanCatalogService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/service-plans")
public class ServicePlanCatalogController {
    private final ServicePlanCatalogService service;

    @GetMapping
    public ResponseEntity<ApiResponse<List<CatalogServicePlanDto>>> list() {
        return ResponseEntity.ok(ApiResponse.success("Service plans retrieved", service.list()));
    }
}
