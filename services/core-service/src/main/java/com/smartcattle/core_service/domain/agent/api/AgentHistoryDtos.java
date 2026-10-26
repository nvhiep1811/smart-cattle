package com.smartcattle.core_service.domain.agent.api;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ProposalResponse;
import java.time.Instant;

/** Read-only list projections; single-row shapes stay in AgentDtos / BusinessActionPayloads. */
public final class AgentHistoryDtos {
    private AgentHistoryDtos() { }

    public record ProposalSummary(ProposalResponse proposal, Instant createdAt, Instant decidedAt) { }

    /** Public lifecycle as returned by ProposalResponse (PENDING past expiresAt reads as EXPIRED). */
    public enum ProposalStatusFilter { PENDING, CONFIRMED_PENDING_EXECUTION, REJECTED, EXPIRED }
}
