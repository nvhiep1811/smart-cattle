package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.dto.FarmDto;
import com.smartcattle.core_service.domain.farm.service.FarmService;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/farms/{farmId}")
@RequiredArgsConstructor
public class FarmController {
    private final FarmService service;
    @GetMapping
    public ApiResponse<FarmDto> get(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Farm retrieved", service.get(farmId));
    }
    @PatchMapping
    public ApiResponse<FarmDto> update(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm,
            @RequestBody Map<String, Object> request) {
        checkSelector(farmId, selectedFarm);
        validateUpdateRequest(request);
        return ApiResponse.success("SUCCESS", "Farm updated",
                service.updateDetails(farmId, request.containsKey("name"), (String) request.get("name"),
                        request.containsKey("address"), (String) request.get("address")));
    }
    @PatchMapping("/location")
    public ApiResponse<FarmDto> updateLocation(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm,
            @RequestBody Map<String, Object> request) {
        checkSelector(farmId, selectedFarm);
        if (request == null || request.isEmpty() || request.size() > 2
                || request.keySet().stream().anyMatch(key -> !"countryCode".equals(key) && !"provinceCode".equals(key))
                || (request.containsKey("countryCode") && !(request.get("countryCode") instanceof String))
                || (request.get("provinceCode") != null && !(request.get("provinceCode") instanceof String))) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return ApiResponse.success("SUCCESS", "Farm location updated",
                service.updateLocation(farmId, request.containsKey("countryCode"),
                        (String) request.get("countryCode"), request.containsKey("provinceCode"),
                        (String) request.get("provinceCode")));
    }
    private void checkSelector(UUID farmId, UUID selectedFarm) {
        if (selectedFarm != null && !farmId.equals(selectedFarm)) throw new AppException(ErrorCode.INVALID_INPUT);
    }

    private void validateUpdateRequest(Map<String, Object> request) {
        if (request == null || request.isEmpty() || request.size() > 2
                || request.keySet().stream().anyMatch(key -> !"name".equals(key) && !"address".equals(key))) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        Object name = request.get("name");
        if (request.containsKey("name")
                && (!(name instanceof String value) || value.isBlank() || value.length() > 150)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        Object address = request.get("address");
        if (request.containsKey("address") && address != null
                && (!(address instanceof String value) || value.length() > 500)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
    }
}
