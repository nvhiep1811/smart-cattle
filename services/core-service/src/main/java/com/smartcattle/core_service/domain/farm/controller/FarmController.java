package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.dto.FarmDto;
import com.smartcattle.core_service.domain.farm.service.FarmService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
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
    public record RenameRequest(@NotBlank @Size(max = 150) String name) { }
    @GetMapping
    public ApiResponse<FarmDto> get(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Farm retrieved", service.get(farmId));
    }
    @PatchMapping
    public ApiResponse<FarmDto> update(@PathVariable UUID farmId,
            @RequestHeader(value = "X-Farm-Id", required = false) UUID selectedFarm,
            @Valid @RequestBody RenameRequest request) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Farm updated", service.rename(farmId, request.name()));
    }
    private void checkSelector(UUID farmId, UUID selectedFarm) {
        if (selectedFarm != null && !farmId.equals(selectedFarm)) throw new AppException(ErrorCode.INVALID_INPUT);
    }
}
