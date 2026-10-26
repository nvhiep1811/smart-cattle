package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentActionDraftDtos.DraftResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/agent/conversations")
public class AgentActionDraftController {
    private final AgentActionDraftService service;

    @PostMapping("/{conversationId}/action-drafts")
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 10, keyPrefix = "agent_action_draft:", actorScoped = true)
    public ApiResponse<DraftResponse> draft(@RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
                                            @PathVariable UUID conversationId, @RequestBody JsonNode body,
                                            @RequestHeader("Idempotency-Key") String requestKey) {
        if (body == null || !body.isObject() || body.size() != 1
                || !body.has("content") || !body.path("content").isString()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid action draft request");
        }
        return ApiResponse.success("SUCCESS", "Agent action draft", service.draft(
                farmId, conversationId, body.path("content").asString(), requestKey));
    }
}
