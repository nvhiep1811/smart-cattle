package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ProposalResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequiredArgsConstructor
@RequestMapping("/agent")
public class AgentActionProposalController {
    private final AgentActionProposalService service;
    private final ActionPayloadCodec input;
    private final AgentActionExecutionFacade executor;

    @PostMapping("/conversations/{conversationId}/action-proposals")
    @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit = 10, keyPrefix = "agent_action_proposal_create:")
    public ApiResponse<ProposalResponse> create(@RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
                                                @PathVariable UUID conversationId, @RequestBody JsonNode body) {
        service.ensureEnabled();
        return ApiResponse.success("SUCCESS", "Agent action proposal created",
                service.create(farmId, conversationId, input.parse(body)));
    }

    @GetMapping("/action-proposals/{proposalId}")
    @RateLimit(limit = 60, keyPrefix = "agent_action_proposal_read:")
    public ApiResponse<ProposalResponse> get(@RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
                                             @PathVariable UUID proposalId) {
        return ApiResponse.success("SUCCESS", "Agent action proposal", service.get(farmId, proposalId));
    }

    @PostMapping("/action-proposals/{proposalId}/confirm")
    @RateLimit(limit = 20, keyPrefix = "agent_action_proposal_confirm:")
    public ApiResponse<ProposalResponse> confirm(@RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
                                                 @PathVariable UUID proposalId) {
        return ApiResponse.success("SUCCESS", "Agent action proposal confirmed",
                service.confirm(farmId, proposalId));
    }

    @PostMapping("/action-proposals/{proposalId}/reject")
    @RateLimit(limit = 20, keyPrefix = "agent_action_proposal_reject:")
    public ApiResponse<ProposalResponse> reject(@RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
                                                @PathVariable UUID proposalId) {
        return ApiResponse.success("SUCCESS", "Agent action proposal rejected",
                service.reject(farmId, proposalId));
    }

    @PostMapping("/action-proposals/{proposalId}/execute")
    @RateLimit(limit = 10, keyPrefix = "agent_action_execute:")
    public ApiResponse<ProposalResponse> execute(@RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
                                                 @PathVariable UUID proposalId) {
        return ApiResponse.success("SUCCESS", "Agent action executed", executor.execute(farmId, proposalId));
    }
}
