package com.smartcattle.core_service.domain.reporting.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.reporting.dto.LotEconomicsDtos.LotEconomics;
import com.smartcattle.core_service.domain.reporting.dto.LotEconomicsDtos.LotHerd;
import com.smartcattle.core_service.domain.reporting.service.LotEconomicsService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

// Contract: docs/api/openapi-core-v1.yaml. Owners only.
@RestController
@RequiredArgsConstructor
public class LotEconomicsController {
    private final LotEconomicsService service;
    @GetMapping("/production-batches/{id}/economics")
    public ApiResponse<LotEconomics> economics(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ApiResponse.success("SUCCESS","Operation completed successfully",service.economics(farm,id));
    }

    @GetMapping("/production-batches/{id}/herd")
    public ApiResponse<LotHerd> herd(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Operation completed successfully", service.herd(farm, id));
    }
}
