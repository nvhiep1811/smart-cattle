package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.DraftDecision;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.DraftResponse;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.Kind;
import com.smartcattle.core_service.domain.agent.AgentActionDraftService.Admission;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ProposalResponse;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class AgentActionDraftPersistence {
    private static final String UNAVAILABLE_MESSAGE = "Tạm thời chưa thể tạo đề xuất. Vui lòng thử lại.";

    private final AgentActionProposalService proposals;
    private final AgentConversationRepository conversations;
    private final AiUsageService usage;

    public DraftResponse complete(AiAdmissionHandle handle, UUID farmId, UUID actorId, UUID conversationId,
                                 String content, DraftDecision decision, Admission admission) {
        Objects.requireNonNull(admission).requireFor(farmId, actorId, conversationId);
        if (!farmId.equals(handle.farmId()) || !actorId.equals(handle.actorId())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return usage.complete(handle, () -> persist(farmId, actorId, conversationId, content, decision, admission));
    }

    private AiCompletion<DraftResponse> persist(UUID farmId, UUID actorId, UUID conversationId,
                                                String content, DraftDecision decision, Admission admission) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        UUID assistantId = conversations.saveDraftExchange(farmId, actorId, conversationId, content, decision.message());
        ProposalResponse proposal = null;
        if (decision.kind() == Kind.PROPOSAL) {
            proposal = decision.action() == null
                    ? proposals.createAdmittedDraft(farmId, conversationId, decision.request(), admission)
                    : proposals.createTypedAdmittedDraft(farmId, conversationId, decision.toolName(), decision.action(), admission);
        }
        return new AiCompletion<>(new DraftResponse(decision.kind(), decision.message(), proposal),
                new AiResultRef(AiOperationKind.AGENT_DRAFT, assistantId, decision.kind().name(),
                        decision.message(), proposal == null ? null : proposal.proposalId()));
    }

    @Transactional(readOnly = true)
    public DraftResponse replay(UUID farmId, UUID actorId, UUID conversationId, AiResultRef result) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        if (result == null || result.kind() != AiOperationKind.AGENT_DRAFT || result.resourceId() == null
                || result.safeDraftMessage() == null || result.safeDraftMessage().isBlank()
                || result.safeDraftMessage().length() > 2000 || result.safeDraftMessage().indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        Kind kind;
        try { kind = Kind.valueOf(result.draftKind()); }
        catch (IllegalArgumentException | NullPointerException invalid) { throw new AppException(ErrorCode.CONFLICT); }
        if ((kind == Kind.PROPOSAL) != (result.proposalId() != null)) throw new AppException(ErrorCode.CONFLICT);
        conversations.requireDraftMessage(farmId, actorId, conversationId, result.resourceId());
        ProposalResponse proposal = result.proposalId() == null ? null : proposals.get(farmId, result.proposalId());
        if (proposal != null && !conversationId.equals(proposal.conversationId())) {
            throw new AgentConversationNotFoundException();
        }
        return new DraftResponse(kind, result.safeDraftMessage(), proposal);
    }

    @Transactional
    public void persistFailureExchange(UUID farmId, UUID actorId, UUID conversationId, String content) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        conversations.saveDraftExchange(farmId, actorId, conversationId, content, UNAVAILABLE_MESSAGE);
    }
}
