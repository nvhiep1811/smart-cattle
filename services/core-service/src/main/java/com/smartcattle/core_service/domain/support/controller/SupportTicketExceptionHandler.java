package com.smartcattle.core_service.domain.support.controller;

import com.smartcattle.core_service.domain.support.exception.SupportTicketNotFoundException;

import com.smartcattle.core_service.common.ApiResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(-1)
public class SupportTicketExceptionHandler {
    @ExceptionHandler(SupportTicketNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(SupportTicketNotFoundException exception) {
        return ResponseEntity.status(404).body(ApiResponse.error("SUPPORT_TICKET_NOT_FOUND", exception.getMessage()));
    }
}
