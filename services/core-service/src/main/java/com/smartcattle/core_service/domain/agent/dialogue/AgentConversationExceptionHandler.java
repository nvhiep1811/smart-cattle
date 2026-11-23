package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.ApiResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(-1)
public class AgentConversationExceptionHandler {
    @ExceptionHandler(AgentConversationNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(AgentConversationNotFoundException exception) {
        return ResponseEntity.status(404)
                .body(ApiResponse.error("AGENT_CONVERSATION_NOT_FOUND", exception.getMessage()));
    }
}
