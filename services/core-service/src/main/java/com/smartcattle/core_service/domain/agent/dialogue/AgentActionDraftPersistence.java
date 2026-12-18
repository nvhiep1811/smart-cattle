package com.smartcattle.core_service.domain.agent.dialogue;



import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentActionDraftDtos.DraftDecision;
import com.smartcattle.core_service.domain.agent.api.AgentActionDraftDtos.DraftResponse;
import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts.Kind;
import com.smartcattle.core_service.domain.agent.dialogue.AgentActionDraftService.Admission;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository.DraftHistoryOutcome;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ProposalResponse;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.CanonicalRequest;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.View;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalService;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalAuthorization;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolProposalInput;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.Objects;
import com.smartcattle.core_service.common.i18n.UiLocale;
import org.springframework.context.MessageSource;

@Service
@RequiredArgsConstructor
public class AgentActionDraftPersistence {
    private final MessageSource messages;

    private final AgentActionProposalService proposals;
    private final AgentConversationRepository conversations;
    private final AiUsageService usage;
    private final AgentDraftContextService draftContexts;
    private final DelegatedProposalService delegations;
    private final DelegatedProposalAuthorization delegatedAuthority;
    private final BusinessToolCatalog catalog;
    private final BusinessToolProposalInput input;
    private final JsonMapper json;
    private final AiInvocationCoordinator invocations;

    public DelegatedProposalDtos.DraftResponse completeDelegated(AiAdmissionHandle handle, UUID farmId, UUID actorId,
            UUID conversationId, String content, DraftDecision decision, Admission admission, RequesterSnapshot requester,
            Runnable currentInvocation) {
        return completeDelegated(handle, farmId, actorId, conversationId, content, decision, admission, requester,
                currentInvocation, null);
    }

    DelegatedProposalDtos.DraftResponse completeDelegated(AiAdmissionHandle handle, UUID farmId, UUID actorId,
            UUID conversationId, String content, DraftDecision decision, Admission admission, RequesterSnapshot requester,
            Runnable currentInvocation, AgentDraftContext draftContext) {
        Objects.requireNonNull(admission).requireFor(farmId, actorId, conversationId);
        if (!farmId.equals(handle.farmId()) || !actorId.equals(handle.actorId()) || !farmId.equals(requester.farmId())
                || !actorId.equals(requester.userId()) || !conversationId.equals(requester.conversationId())) throw new AppException(ErrorCode.FORBIDDEN);
        return usage.complete(handle, () -> delegatedAuthority.lock(requester, null), () -> {
            delegatedAuthority.requireSubmissionIdentity(requester); currentInvocation.run();
            UUID assistant = conversations.saveDraftExchange(farmId, actorId, conversationId, content,
                    decision.message(), historyOutcome(draftContext, decision.kind()));
            if (draftContext != null) draftContexts.recordOutcome(draftContext, decision.kind(), 2);
            View proposal = null;
            if (decision.kind() == Kind.PROPOSAL) {
                String tool = decision.action() == null ? "care_schedule.create" : decision.toolName();
                var definition = catalog.writeDefinitions().stream().filter(d -> catalog.internalWrite(d.name()).equals(tool))
                        .findFirst().orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT));
                var envelope = json.createObjectNode().put("idempotencyKey", handle.operationId().toString()).put("approvalMode", "OWNER");
                envelope.set("arguments", json.valueToTree(decision.action() == null ? decision.request() : decision.action().command().payload()));
                var parsed = input.parse(definition, tool, envelope);
                proposal = delegations.create(requester, new CanonicalRequest(parsed.key(), tool, parsed.approvalMode(), parsed.command(), parsed.fingerprint()));
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    delegatedAuthority.requireCurrent(requester); currentInvocation.run();
                }
            });
            return new AiCompletion<>(new DelegatedProposalDtos.DraftResponse(decision.kind(), decision.message(), proposal),
                    new AiResultRef(AiOperationKind.AGENT_DRAFT, assistant, decision.kind().name(), decision.message(),
                            proposal == null ? null : proposal.proposalId()));
        });
    }

    @Transactional(readOnly = true)
    public DelegatedProposalDtos.DraftResponse replayDelegated(UUID farmId, UUID actorId, UUID conversationId, AiResultRef result) {
        delegatedAuthority.requireAgentRequester(farmId, conversationId);
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        Kind kind = replayKind(farmId, actorId, conversationId, result);
        View proposal = result.proposalId() == null ? null : delegations.find(farmId, result.proposalId());
        // The message reference is conversation-bound; proposal source ownership is checked separately by find().
        if (proposal != null && !actorId.equals(proposal.requesterId())) throw new AppException(ErrorCode.FORBIDDEN);
        return new DelegatedProposalDtos.DraftResponse(kind, result.safeDraftMessage(), proposal);
    }

    public DraftResponse complete(AiAdmissionHandle handle, UUID farmId, UUID actorId, UUID conversationId,
                                 String content, DraftDecision decision, Admission admission, AiInvocationContext invocation) {
        return complete(handle, farmId, actorId, conversationId, content, decision, admission, invocation, null);
    }

    DraftResponse complete(AiAdmissionHandle handle, UUID farmId, UUID actorId, UUID conversationId,
                           String content, DraftDecision decision, Admission admission,
                           AiInvocationContext invocation, AgentDraftContext draftContext) {
        Objects.requireNonNull(admission).requireFor(farmId, actorId, conversationId);
        if (!farmId.equals(handle.farmId()) || !actorId.equals(handle.actorId()) || invocation == null
                || !farmId.equals(invocation.farmId()) || !actorId.equals(invocation.actorId())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return usage.complete(handle, () -> invocations.lockForCompletion(invocation), () -> {
            invocations.fenceCompletion(invocation);
            return persist(farmId, actorId, conversationId, content, decision, admission, draftContext);
        });
    }

    private AiCompletion<DraftResponse> persist(UUID farmId, UUID actorId, UUID conversationId,
                                                String content, DraftDecision decision, Admission admission,
                                                AgentDraftContext draftContext) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        UUID replaced = decision.kind() == Kind.PROPOSAL && draftContext != null
                ? draftContext.revisableProposalId() : null;
        UUID assistantId = conversations.saveDraftExchange(farmId, actorId, conversationId, content,
                decision.message(), historyOutcome(draftContext, decision.kind()), replaced);
        var original = draftContext != null && draftContext.isProposalRevision()
                ? proposals.lockEditable(farmId, conversationId, draftContext.revisableProposalId()) : null;
        ProposalResponse proposal = null;
        if (decision.kind() == Kind.PROPOSAL) {
            proposal = decision.action() == null
                    ? proposals.createAdmittedDraft(farmId, conversationId, decision.request(), admission)
                    : proposals.createTypedAdmittedDraft(farmId, conversationId, decision.toolName(), decision.action(), admission);
            if (original != null) proposals.supersede(original, proposal.toolName());
        }
        if (draftContext != null) {
            WorkRevision validated = null;
            if (decision.action() != null && decision.action().command() instanceof BusinessActionCommand.WorkTask work) {
                validated = new WorkRevision(work.payload(), null);
            } else if (decision.kind() == Kind.CLARIFICATION && draftContext.revision() != null
                    && original != null && original.proposedChanges() instanceof BusinessActionCommand.WorkTask work) {
                // A fully parsed edit awaiting only its deadline is revalidated on the next turn.
                // Source/domain failures instead roll the working copy back to the approved inputs.
                var edit = draftContext.revision();
                validated = "deadline-early".equals(edit.question()) ? edit
                        : new WorkRevision(work.payload(), edit.question());
            }
            draftContexts.recordOutcome(draftContext, decision.kind(), 2, proposal == null ? null : proposal.proposalId(),
                    decision.awaitsWorkFinish(), validated);
        }
        return new AiCompletion<>(new DraftResponse(decision.kind(), decision.message(), proposal),
                new AiResultRef(AiOperationKind.AGENT_DRAFT, assistantId, decision.kind().name(),
                        decision.message(), proposal == null ? null : proposal.proposalId()));
    }

    @Transactional(readOnly = true)
    public DraftResponse replay(UUID farmId, UUID actorId, UUID conversationId, AiResultRef result) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        Kind kind = replayKind(farmId, actorId, conversationId, result);
        ProposalResponse proposal = result.proposalId() == null ? null : proposals.get(farmId, result.proposalId());
        if (proposal != null && !conversationId.equals(proposal.conversationId())) {
            throw new AgentConversationNotFoundException();
        }
        return new DraftResponse(kind, result.safeDraftMessage(), proposal);
    }

    private static DraftHistoryOutcome historyOutcome(AgentDraftContext context, Kind kind) {
        if (context == null) return null;
        if (context.isActionCancelled()) return DraftHistoryOutcome.CANCELLED;
        return kind == Kind.CLARIFICATION ? DraftHistoryOutcome.CLARIFICATION : null;
    }

    private Kind replayKind(UUID farmId, UUID actorId, UUID conversationId, AiResultRef result) {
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
        return kind;
    }

    @Transactional
    public void persistFailureExchange(UUID farmId, UUID actorId, UUID conversationId, String content) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        conversations.saveDraftExchange(farmId, actorId, conversationId, content,
                messages.getMessage("agent.draft.failure", null, UiLocale.current()), DraftHistoryOutcome.FAILED);
    }
}
