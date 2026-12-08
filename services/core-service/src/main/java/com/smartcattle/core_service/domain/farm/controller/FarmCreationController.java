package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Created;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Request;
import com.smartcattle.core_service.domain.farm.service.FarmCreationService;
import com.smartcattle.core_service.domain.farm.spi.FarmCapacity.LimitReached;
import com.smartcattle.core_service.domain.farm.spi.FarmCapacity.PlanLimit;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class FarmCreationController {
    private final FarmCreationService service;

    @PostMapping("/farms")
    @RateLimit(limit = 5, durationSeconds = 60, actorScoped = true,
            keyPrefix = "rate_limit:farm-create:", limitProperty = "app.farm-creation.requests-per-minute")
    public ResponseEntity<ApiResponse<Created>> create(@RequestHeader(value = "X-Farm-Id", required = false) UUID authorizingFarm,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Request request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("SUCCESS", "Farm created",
                service.create(authorizingFarm, key, request)));
    }

    @ExceptionHandler(LimitReached.class)
    public ResponseEntity<ApiResponse<PlanLimit>> farmLimitReached(LimitReached failure) {
        var code = failure.getErrorCode();
        return ResponseEntity.status(code.getHttpStatus()).body(ApiResponse.<PlanLimit>builder()
                .success(false).code(code.getCode()).message(failure.getMessage()).data(failure.getPlanLimit()).build());
    }
}
