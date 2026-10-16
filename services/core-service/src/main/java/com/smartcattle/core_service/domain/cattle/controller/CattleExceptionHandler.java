package com.smartcattle.core_service.domain.cattle.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.core.annotation.Order;

@RestControllerAdvice
@Order(-1)
public class CattleExceptionHandler {
    @ExceptionHandler(CattleNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(CattleNotFoundException ex) {
        return ResponseEntity.status(404).body(ApiResponse.error("RESOURCE_NOT_FOUND", ex.getMessage()));
    }
}
