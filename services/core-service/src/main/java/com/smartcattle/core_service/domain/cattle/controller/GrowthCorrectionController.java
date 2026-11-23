package com.smartcattle.core_service.domain.cattle.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.CorrectRequest;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.Correction;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.Detail;
import com.smartcattle.core_service.domain.cattle.service.GrowthCorrectionService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/cattle/{cattleId}/growth-records/{growthId}")
public class GrowthCorrectionController {
    private final GrowthCorrectionService service;
    @GetMapping
    @RateLimit(limit=120, actorScoped=true, keyPrefix="growth_detail:")
    public ApiResponse<Detail> detail(@RequestHeader(value="X-Farm-Id",required=false) UUID farmId,
            @PathVariable UUID cattleId, @PathVariable UUID growthId) {
        return ApiResponse.success("SUCCESS","Operation completed successfully",service.detail(farmId,cattleId,growthId));
    }
    @PatchMapping
    @RateLimit(limit=60, actorScoped=true, keyPrefix="growth_correction:")
    public ApiResponse<Detail> correct(@RequestHeader(value="X-Farm-Id",required=false) UUID farmId,
            @PathVariable UUID cattleId, @PathVariable UUID growthId,
            @RequestHeader(value="Idempotency-Key",required=false) String key, @Valid @RequestBody CorrectRequest request) {
        return ApiResponse.success("SUCCESS","Operation completed successfully",service.correct(farmId,cattleId,growthId,key,request));
    }
    @GetMapping("/corrections")
    @RateLimit(limit=120, actorScoped=true, keyPrefix="growth_correction_history:")
    public ApiResponse<PageResponse<Correction>> corrections(@RequestHeader(value="X-Farm-Id",required=false) UUID farmId,
            @PathVariable UUID cattleId, @PathVariable UUID growthId,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("SUCCESS","Operation completed successfully",service.corrections(farmId,cattleId,growthId,page,size));
    }
}
