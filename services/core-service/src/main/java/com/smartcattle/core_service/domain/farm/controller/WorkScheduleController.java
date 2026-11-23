package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.dto.WorkScheduleDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.farm.dto.WorkScheduleDtos.WorkSchedule;
import com.smartcattle.core_service.domain.farm.service.WorkScheduleService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/farms/{farmId}/work-schedule")
@RequiredArgsConstructor
public class WorkScheduleController {
    private final WorkScheduleService schedules;

    @GetMapping
    public ApiResponse<WorkSchedule> get(@PathVariable UUID farmId, @RequestHeader("X-Farm-Id") UUID selectedFarm) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Work schedule retrieved", schedules.get(farmId));
    }

    @PutMapping
    @RateLimit(limit = 10, durationSeconds = 60, actorScoped = true, keyPrefix = "work_schedule:")
    public ApiResponse<WorkSchedule> replace(@PathVariable UUID farmId, @RequestHeader("X-Farm-Id") UUID selectedFarm,
            @Valid @RequestBody ScheduleRequest request) {
        checkSelector(farmId, selectedFarm);
        return ApiResponse.success("SUCCESS", "Work schedule saved", schedules.replace(farmId, request));
    }

    private void checkSelector(UUID farmId, UUID selectedFarm) {
        if (!farmId.equals(selectedFarm)) throw new AppException(ErrorCode.INVALID_INPUT);
    }
}
