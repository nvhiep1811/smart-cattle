package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.View;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.DraftResponse;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalService;
import com.smartcattle.core_service.domain.business_tool.dto.StructuredProposalBody;
import java.util.UUID;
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

@RestController @RequiredArgsConstructor @RequestMapping("/agent/conversations")
public class AgentDelegatedActionController {
    private final DelegatedProposalService proposals;
    private final AgentActionDraftService drafts;
    @PostMapping("/{id}/delegated-action-drafts") @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 10, actorScoped = true, keyPrefix = "agent-delegated-draft:")
    public ApiResponse<DraftResponse> draft(@PathVariable UUID id, @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1 || !body.path("content").isString())
            throw new AppException(ErrorCode.INVALID_INPUT);
        return ApiResponse.success("SUCCESS", "Delegated action draft", drafts.draftDelegated(farm, id, body.path("content").asString(), key));
    }
    @PostMapping("/{id}/delegated-action-proposals") @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 20, actorScoped = true, keyPrefix = "agent-delegated-structured:")
    public ApiResponse<View> structured(@PathVariable UUID id, @RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @RequestHeader("Idempotency-Key") String key, @RequestBody StructuredProposalBody body) {
        UUID parsed;
        try {
            parsed = UUID.fromString(key);
            if (!parsed.toString().equalsIgnoreCase(key)) throw new IllegalArgumentException();
        } catch (IllegalArgumentException invalid) { throw new AppException(ErrorCode.INVALID_INPUT); }
        return ApiResponse.success("SUCCESS", "Delegated proposal created", proposals.structured(farm, id, parsed, body.value()));
    }
}
