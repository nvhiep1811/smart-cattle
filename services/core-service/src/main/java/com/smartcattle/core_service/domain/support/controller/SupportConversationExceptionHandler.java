package com.smartcattle.core_service.domain.support.controller;

import com.smartcattle.core_service.domain.support.exception.SupportConversationNotFoundException;

import com.smartcattle.core_service.common.ApiResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(-1)
public class SupportConversationExceptionHandler {
    @ExceptionHandler(SupportConversationNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(SupportConversationNotFoundException exception) {
        return ResponseEntity.status(404)
                .body(ApiResponse.error("SUPPORT_CONVERSATION_NOT_FOUND", exception.getMessage()));
    }
}
