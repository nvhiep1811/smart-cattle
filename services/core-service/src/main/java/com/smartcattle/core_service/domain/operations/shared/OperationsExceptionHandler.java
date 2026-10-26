package com.smartcattle.core_service.domain.operations.shared;
import com.smartcattle.core_service.common.ApiResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestControllerAdvice @Order(-1)
public class OperationsExceptionHandler {
    @ExceptionHandler(OperationsNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(OperationsNotFoundException ex) {
        return ResponseEntity.status(404).body(ApiResponse.error("RESOURCE_NOT_FOUND",ex.getMessage()));
    }
}
