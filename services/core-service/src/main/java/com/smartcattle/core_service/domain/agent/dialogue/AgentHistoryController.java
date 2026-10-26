package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentHistoryDtos.ProposalStatusFilter;
import com.smartcattle.core_service.domain.agent.api.AgentHistoryDtos.ProposalSummary;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only owner-scoped activity log; the conversation sidebar uses GET /agent/conversations. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/agent")
public class AgentHistoryController {
    private final AgentHistoryService service;

    @GetMapping("/action-proposals")
    @RateLimit(limit = 60, keyPrefix = "agent_action_proposal_list:")
    public ApiResponse<PageResponse<ProposalSummary>> proposals(
            @RequestHeader(value = "X-Farm-Id", required = false) UUID farmId,
            @RequestParam(required = false) UUID conversationId,
            @RequestParam(required = false) ProposalStatusFilter status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success("SUCCESS", "Agent action proposals",
                service.proposals(farmId, conversationId, status, page, size));
    }
}
