package com.smartcattle.core_service.domain.business_tool.api;

import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import java.util.Optional;
import java.util.UUID;

/** Draft storage/status only: deliberately excludes confirmation, execution and audit state mutation. */
public interface ProposalDrafts {
    enum Kind { PROPOSAL, CLARIFICATION, UNSUPPORTED }

    ProposalSnapshot create(UUID farmId, UUID actorId, UUID conversationId, BusinessActionPayloads.CreateRequest request);
    ProposalSnapshot createTyped(UUID farmId, UUID actorId, UUID conversationId, String toolName, ValidatedAction action);
    ProposalSnapshot findOwned(UUID farmId, UUID actorId, UUID proposalId);
    ProposalSnapshot lockOwned(UUID farmId, UUID actorId, UUID proposalId);
    SourceProposalSnapshot createMcp(Context context, UUID grantId, String toolName, ValidatedAction action,
            UUID requestKey, String fingerprint);
    SourceProposalSnapshot findMcpOwned(Context context, UUID id);
    SourceProposalSnapshot lockMcpOwned(Context context, UUID id);
    Optional<SourceProposalSnapshot> findMcpReplay(Context context, String tool, UUID key);
    SourceProposalSnapshot findMcpForCreator(UUID actor, UUID id);
}
