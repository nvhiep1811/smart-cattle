package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.ApiResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(-1)
public class AgentActionProposalExceptionHandler {
    @ExceptionHandler(AgentActionProposalNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(AgentActionProposalNotFoundException exception) {
        return ResponseEntity.status(404)
                .body(ApiResponse.error("AGENT_ACTION_PROPOSAL_NOT_FOUND", exception.getMessage()));
    }
}
