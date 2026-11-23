package com.smartcattle.core_service.domain.platform.farm;

import com.smartcattle.core_service.common.ApiResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(-1)
public class PlatformFarmExceptionHandler {
    @ExceptionHandler(PlatformFarmNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(PlatformFarmNotFoundException exception) {
        return ResponseEntity.status(404).body(ApiResponse.error("FARM_NOT_FOUND", exception.getMessage()));
    }
}
