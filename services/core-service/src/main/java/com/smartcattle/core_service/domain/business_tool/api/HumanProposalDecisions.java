package com.smartcattle.core_service.domain.business_tool.api;

import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.UUID;

/** Application-only transitions after authenticated SmartCattle approval, locks and fresh source checks.
 * Never publish these methods as MCP tools. Source callbacks remain mandatory at execution and commit.
 */
public interface HumanProposalDecisions {
    void confirm(ProposalSnapshot proposal, UUID actor, Runnable currentPolicy);
    void reject(ProposalSnapshot proposal, UUID actor);
    void execute(ProposalSnapshot proposal, UUID actor, Runnable executionPolicy, Runnable commitPolicy);
    void recordExpiry(ProposalSnapshot proposal, UUID actor);
    void recordFailure(ProposalSnapshot proposal, UUID actor, ErrorCode code);
}
