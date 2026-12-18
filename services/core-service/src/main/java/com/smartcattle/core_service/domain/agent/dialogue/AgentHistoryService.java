package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.agent.api.AgentHistoryDtos.ProposalStatusFilter;
import com.smartcattle.core_service.domain.agent.api.AgentHistoryDtos.ProposalSummary;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owner-scoped activity log of the actor's own assistant proposals. */
@Service
@RequiredArgsConstructor
public class AgentHistoryService {
    private final TenantAccessPolicy access;
    private final ProposalRepository proposals;
    private final AgentActionProposalService proposalService;
    private final AgentConversationRepository conversations;

    @Transactional(readOnly = true)
    public PageResponse<ProposalSummary> proposals(UUID farmId, UUID conversationId, ProposalStatusFilter status,
                                                   int page, int size) {
        proposalService.ensureEnabled();
        PageResponse.validate(page, size);
        var membership = requireFarm(farmId);
        UUID actor = membership.getUser().getId();
        Set<String> tools = AgentProposalToolRoles.toolsFor(membership.getFarmRole() == FarmRole.FARM_OWNER);
        String filter = status == null ? null : status.name();
        var pageRows = proposals.listOwned(farmId, actor, tools, conversationId, filter, page, size);
        var superseded = conversations.supersededProposals(farmId, actor, pageRows.stream()
                .filter(row -> "REJECTED".equals(row.proposal().confirmationStatus()))
                .map(row -> row.proposal().id()).toList());
        var rows = pageRows.stream()
                .map(row -> new ProposalSummary(proposalService.response(row.proposal(), superseded.contains(row.proposal().id())),
                        row.createdAt(), row.decidedAt()))
                .toList();
        return PageResponse.of(rows, page, size, proposals.countOwned(farmId, actor, tools, conversationId, filter));
    }

    private FarmMembership requireFarm(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farmId, false);
    }
}
