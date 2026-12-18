package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.business_tool.api.FeedingInCarePlan;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;


import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentActionDraftDtos.DraftDecision;
import com.smartcattle.core_service.domain.agent.api.AgentActionDraftDtos.DraftResponse;
import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts.Kind;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalAuthorization;
import com.smartcattle.core_service.domain.business_tool.service.BusinessProposalPolicy;
import com.smartcattle.core_service.config.properties.DelegatedProposalProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import java.util.function.Function;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;
import java.util.Map;
import com.smartcattle.core_service.common.i18n.UiLocale;
import org.springframework.context.MessageSource;
import com.smartcattle.core_service.domain.agent.planning.AgentDraftPromptContext;

@Service
@RequiredArgsConstructor
public class AgentActionDraftService {
    private static final Pattern WORKER_RECORD_INTENT = Pattern.compile(
            "ghi nhận chăm sóc|ghi nhận cho ăn|ghi nhận tiêm phòng|ghi (?:nhận )?cân|cân nặng|"
                    + "ghi nhận đã (?:chăm sóc|tắm|chải lông|vệ sinh|kiểm tra|cắt móng|tiêm|cho ăn)|"
                    + "\\b(?:care record|feeding log|vaccination record|record weight|weigh(?:ed|ing)?)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern OWNER_ONLY_INTENT = Pattern.compile(
            "xuất bán|kế hoạch bán|chuyển chuồng|điều chuyển|phân công|giao việc|tạo công việc|"
                    + "(?:lên|tạo|lập)\\s+(?:lịch|kế hoạch)\\s+(?:chăm sóc|cho ăn|tiêm)|vệ sinh(?:\\s+chuồng)?|kiểm tra chuồng|"
                    + "tài khoản người dùng|danh sách nhân viên|nhân viên trại|"
                    + "\\b(?:sale plan|sell plan|work task|care schedule|feeding schedule|vaccination schedule|"
                    + "schedule\\s+(?:care|feeding|vaccination)|(?:create|assign|plan)\\s+(?:a\\s+)?(?:care|feeding|vaccination|sale|work)|"
                    + "move\\s+(?:cow|cattle)|cattle\\s+movement|clean(?:\\s+barn)?|inspect(?:\\s+barn)?|"
                    + "worker emails?|internal user ids?)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DELEGATED_FORBIDDEN_INTENT = Pattern.compile(
            "chuyển chuồng|điều chuyển|\\b(?:cattle\\s+movement|move\\s+(?:cow|cattle)|transfer)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private final MessageSource messages;
    private final AgentActionProposalService proposals;
    private final AgentConversationRepository conversations;
    private final AgentActionDraftPlanner planner;
    private final AgentDraftSourcePolicy sourcePolicy;
    private final AgentCattleCodeResolver cattleResolver;
    private final AgentActionDraftPersistence persistence;
    private final BusinessActionRegistry registry;
    private final JsonMapper json;
    private final ObjectMapper providerJson;
    private final AiUsageService usage;
    private final AgentUsageFailures failures;
    private final AiInvocationCoordinator invocations;
    private final DelegatedProposalAuthorization delegatedAuthorization;
    private final BusinessProposalPolicy delegatedPolicy;
    private final DelegatedProposalProperties delegatedProperties;
    private final AgentDraftContextService draftContexts;

    /** Server-issued only after admission; never accepted from a request or planner output. */
    static final class Admission {
        private final UUID farmId;
        private final UUID actorId;
        private final UUID conversationId;

        private Admission(UUID farmId, UUID actorId, UUID conversationId) {
            this.farmId = farmId;
            this.actorId = actorId;
            this.conversationId = conversationId;
        }

        void requireFor(UUID farmId, UUID actorId, UUID conversationId) {
            if (!this.farmId.equals(farmId) || !this.actorId.equals(actorId)
                    || !this.conversationId.equals(conversationId)) throw new AgentConversationNotFoundException();
        }
    }

    public DraftResponse draft(UUID farmId, UUID conversationId, String content, String requestKey) {
        validateContent(content);
        return run(farmId, conversationId, content, null, requestKey, null,
                result -> persistence.replay(farmId, proposals.actor(farmId), conversationId, result),
                (handle, prompt, decision, admission, invocation, draftContext) -> draftContext == null
                        ? persistence.complete(handle, farmId, handle.actorId(), conversationId, prompt, decision,
                                admission, invocation)
                        : persistence.complete(handle, farmId, handle.actorId(), conversationId, prompt, decision,
                                admission, invocation, draftContext));
    }

    public DraftResponse draft(UUID farmId, UUID conversationId, UUID sourceMessageId, String requestKey) {
        if (sourceMessageId == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid action draft request");
        }
        return run(farmId, conversationId, null, sourceMessageId, requestKey, null,
                result -> persistence.replay(farmId, proposals.actor(farmId), conversationId, result),
                (handle, prompt, decision, admission, invocation, draftContext) -> draftContext == null
                        ? persistence.complete(handle, farmId, handle.actorId(), conversationId, prompt, decision,
                                admission, invocation)
                        : persistence.complete(handle, farmId, handle.actorId(), conversationId, prompt, decision,
                                admission, invocation, draftContext));
    }

    public DelegatedProposalDtos.DraftResponse draftDelegated(UUID farmId, UUID conversationId, String content, String requestKey) {
        validateContent(content);
        if (!delegatedProperties.creationEnabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        var requester = delegatedAuthorization.requireAgentRequester(farmId, conversationId);
        return run(farmId, conversationId, content, null, requestKey, requester,
                result -> persistence.replayDelegated(farmId, requester.userId(), conversationId, result),
                (handle, prompt, decision, admission, invocation, draftContext) -> persistence.completeDelegated(
                        handle, farmId, requester.userId(), conversationId, prompt, decision, admission, requester,
                        () -> invocations.requireCurrent(invocation, null), draftContext));
    }

    public DelegatedProposalDtos.DraftResponse draftDelegated(UUID farmId, UUID conversationId, UUID sourceMessageId, String requestKey) {
        if (sourceMessageId == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid action draft request");
        }
        if (!delegatedProperties.creationEnabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        var requester = delegatedAuthorization.requireAgentRequester(farmId, conversationId);
        return run(farmId, conversationId, null, sourceMessageId, requestKey, requester,
                result -> persistence.replayDelegated(farmId, requester.userId(), conversationId, result),
                (handle, prompt, decision, admission, invocation, draftContext) -> persistence.completeDelegated(
                        handle, farmId, requester.userId(), conversationId, prompt, decision, admission, requester,
                        () -> invocations.requireCurrent(invocation, null), draftContext));
    }

    @FunctionalInterface
    private interface Completion<T> {
        T complete(AiAdmissionHandle handle, String prompt, DraftDecision decision, Admission admission,
                   AiInvocationContext invocation, AgentDraftContext draftContext);
    }

    private <T> T run(UUID farmId, UUID conversationId, String content, UUID sourceMessageId, String requestKey,
                      RequesterSnapshot requester, Function<AiResultRef, T> replayResult, Completion<T> completion) {
        UUID actorId = requester == null ? proposals.owner(farmId) : proposals.actor(farmId);
        conversations.get(farmId, actorId, conversationId);
        String resolvedContent = sourceMessageId == null
                ? content
                : conversations.requireSourceUserMessage(farmId, actorId, conversationId, sourceMessageId);
        validateContent(resolvedContent);
        String prompt = resolvedContent.strip();
        String fingerprint = requester == null ? AiRequestFingerprint.agent(AiOperationKind.AGENT_DRAFT, conversationId, prompt)
                : AiRequestFingerprint.agentDelegatedDraft(conversationId, prompt);
        var result = usage.admit(new AiRequest(farmId, actorId, AiOperationKind.AGENT_DRAFT,
                conversationId, requestKey, fingerprint));
        if (result instanceof Replay replay) return replayResult.apply(replay.result());
        AiAdmissionHandle handle = AgentUsageFailures.accepted(result);
        Admission admission = new Admission(farmId, actorId, conversationId);
        AiFailureEvidence evidence = AiFailureEvidence.NO_DISPATCH;
        boolean plannerFinished = false;
        try {
            conversations.requireRoomForExchange(farmId, actorId, conversationId);
            if (sourceMessageId != null) {
                conversations.requireSourceUserMessage(farmId, actorId, conversationId, sourceMessageId);
            }
            var invocation = invocations.begin(farmId, actorId);
            if (!usage.dispatch(handle)) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            invocations.requireCurrent(invocation, null);
            boolean selfOwner = requester == null && proposals.isOwner(farmId);
            AgentTurnTelemetry.phase("lookup");
            AgentDraftContext draftContext = draftContexts.capture(
                    farmId, actorId, conversationId, selfOwner, requester != null, prompt);
            AgentActionDraftChoice choice;
            if (draftContext != null && draftContext.isActionCancelled()) {
                choice = new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null);
            } else if (draftContext != null && draftContext.revision() != null) {
                var revision = draftContext.revision();
                choice = new AgentActionDraftChoice.ProposeTyped("work_task.create",
                        providerJson.valueToTree(json.convertValue(revision.task(), Map.class)));
            } else if (WorkDraftChecks.deadlineProblem(draftContext) != null) {
                choice = new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.MISSING_DETAILS,
                        AgentActionDraftChoice.MissingField.MULTIPLE);
            } else {
                AgentDraftPromptContext promptContext = draftContext == null
                        ? AgentDraftPromptContext.empty()
                        : draftContext.toPromptContext();
                evidence = AiFailureEvidence.UNKNOWN;
                // The model reads the same normalised text the source checks later compare its answer with.
                String modelPrompt = draftContext == null ? prompt : draftContext.currentText();
                AgentTurnTelemetry.phase("planning");
                choice = promptContext.isEmpty()
                        ? planner.plan(invocation, modelPrompt)
                        : planner.plan(invocation, modelPrompt, promptContext);
                evidence = AiFailureEvidence.COMPLETE_NO_RESULT;
            }
            plannerFinished = true;
            AgentTurnTelemetry.phase("validation_save");
            reauthorize(farmId, actorId, conversationId, sourceMessageId);
            if (requester != null) delegatedAuthorization.requireCurrent(requester);
            invocations.requireCurrent(invocation, null);
            return completion.complete(handle, prompt,
                    withExit(decide(farmId, actorId, prompt, AgentDraftDateSnap.apply(choice, draftContext),
                            requester, selfOwner, draftContext), draftContext),
                    admission, invocation, draftContext);
        } catch (RuntimeException error) {
            Runnable history = plannerFinished ? null : () -> persistence.persistFailureExchange(
                    farmId, actorId, conversationId, prompt);
            throw failures.settle(handle, error, evidence, history);
        }
    }

    private void validateContent(String content) {
        if (content == null || content.isBlank() || content.length() > 2000 || content.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent message");
        }
        String prompt = content.strip();
        if (AgentPromptPrivacyPolicy.containsSensitiveData(prompt)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Do not include credentials or payment details in agent messages");
        }
    }

    private void reauthorize(UUID farmId, UUID actorId, UUID conversationId, UUID sourceMessageId) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        conversations.get(farmId, actorId, conversationId);
        if (sourceMessageId != null) {
            conversations.requireSourceUserMessage(farmId, actorId, conversationId, sourceMessageId);
        }
    }

    private ValidatedAction validateDraft(UUID farmId, UUID actorId, String toolName,
            JsonNode payload, String sourceText, AgentDraftContext draftContext) {
        if (!("work_task.create".equals(toolName) || "feeding_schedule.create".equals(toolName)
                || "vaccination_schedule.create".equals(toolName) || "sale_plan.create".equals(toolName)
                || "care_record.create".equals(toolName) || "feeding_log.create".equals(toolName)
                || "vaccination_record.create".equals(toolName) || CattleActionPayloads.supports(toolName))
                || payload == null || !payload.isObject())
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action draft tool is not enabled yet");
        try {
            AgentActionDraftChoice.ProposeTyped typed = new AgentActionDraftChoice.ProposeTyped(
                    toolName, providerJson.readTree(payload.toString()));
            if (draftContext != null) {
                sourcePolicy.validateTyped(sourceText, typed, draftContext);
            } else {
                sourcePolicy.validateTyped(sourceText, typed);
            }
        } catch (JsonProcessingException exception) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action draft is invalid");
        }
        // Transactional business validation still owns eligibility locks, after source grounding.
        return registry.validateStored(farmId, actorId, toolName, payload);
    }

    private DraftDecision decide(UUID farmId, UUID actorId, String prompt, AgentActionDraftChoice choice,
                                 RequesterSnapshot requester, boolean selfOwner, AgentDraftContext draftContext) {
        boolean delegated = requester != null;
        String evidence = draftContext == null ? prompt : draftContext.combinedEvidenceText();
        if (draftContext != null && draftContext.isActionCancelled()) {
            return new DraftDecision(Kind.UNSUPPORTED, text("agent.draft.cancelled"), null);
        }
        if (draftContext != null && draftContext.revision() != null && draftContext.revision().question() != null) {
            var revision = draftContext.revision();
            var question = messages.getMessage("agent.draft.work." + revision.question(),
                    new Object[]{revision.task().busyUntil().toLocalTime()}, UiLocale.current());
            return new DraftDecision(Kind.CLARIFICATION, question, null);
        }
        if (choice instanceof AgentActionDraftChoice.NoAction noAction) {
            if (!delegated && !selfOwner
                    && !WORKER_RECORD_INTENT.matcher(evidence).find()
                    && OWNER_ONLY_INTENT.matcher(evidence).find()) {
                throw new AppException(ErrorCode.FORBIDDEN, "Owner role required");
            }
            if (delegated && noAction.reason() != AgentActionDraftChoice.Reason.UNSUPPORTED
                    && !WORKER_RECORD_INTENT.matcher(evidence).find()
                    && DELEGATED_FORBIDDEN_INTENT.matcher(evidence).find()) {
                throw new AppException(ErrorCode.FORBIDDEN, "Delegated proposal tool forbidden");
            }
            if (noAction.reason() == AgentActionDraftChoice.Reason.UNSUPPORTED) {
                return new DraftDecision(Kind.UNSUPPORTED, text("agent.draft.unsupported"), null);
            }
            if (selfOwner && !delegated && draftContext != null
                    && draftContext.timelineTurns().stream().anyMatch(t -> WorkDraftChecks.isAssignment(t.text()))) {
                var clarification = nextDetail(draftContext, true);
                if (clarification != null) return clarification;
                if (noAction.missingField() == AgentActionDraftChoice.MissingField.TASK_CONTENT) {
                    return new DraftDecision(Kind.CLARIFICATION, text("agent.draft.work.title"), null);
                }
            }
            return new DraftDecision(Kind.CLARIFICATION, missingMessage(noAction.missingField()), null, null, null,
                    noAction.missingField() == AgentActionDraftChoice.MissingField.BUSY_UNTIL);
        }
        if (choice instanceof AgentActionDraftChoice.ProposeTyped proposedTyped) {
            // Security invariant: check tool role before field/source validation to prevent clarification enumeration.
            if (!delegated && !selfOwner && AgentProposalToolRoles.ownerOnly(proposedTyped.toolName())) {
                throw new AppException(ErrorCode.FORBIDDEN, "Owner role required");
            }
            if (delegated && AgentProposalToolRoles.delegatedForbidden(proposedTyped.toolName())) {
                throw new AppException(ErrorCode.FORBIDDEN, "Delegated proposal tool forbidden");
            }
            try {
                ValidatedAction action;
                if (requester == null) action = validateDraft(farmId, actorId, proposedTyped.toolName(),
                        json.readTree(proposedTyped.candidate().toString()), prompt, draftContext);
                else {
                    if (draftContext != null) {
                        sourcePolicy.validateTyped(prompt, proposedTyped, draftContext);
                    } else {
                        sourcePolicy.validateTyped(prompt, proposedTyped);
                    }
                    action = delegatedPolicy.validateForProposal(requester, proposedTyped.toolName(), json.readTree(proposedTyped.candidate().toString()));
                }
                return new DraftDecision(Kind.PROPOSAL,
                        previewMessage(action),
                        null, proposedTyped.toolName(), action);
            } catch (AgentDraftSourcePolicy.Rejected rejected) {
                if (rejected.kind() != AgentDraftSourcePolicy.Kind.UNSUPPORTED && "work_task.create".equals(proposedTyped.toolName())) {
                    var clarification = nextDetail(draftContext, true);
                    if (clarification != null) return clarification;
                }
                return rejected.kind() == AgentDraftSourcePolicy.Kind.UNSUPPORTED
                        ? new DraftDecision(Kind.UNSUPPORTED, text("agent.draft.unsupported"), null)
                        : new DraftDecision(Kind.CLARIFICATION,
                                rejected.missingField() == null
                                        ? typedClarification(proposedTyped.toolName()) + understood(draftContext)
                                        : missingMessage(rejected.missingField()), null, null, null,
                                rejected.missingField() == AgentActionDraftChoice.MissingField.BUSY_UNTIL);
            } catch (FeedingInCarePlan onCalendar) {
                return new DraftDecision(Kind.UNSUPPORTED, text("agent.draft.feed-in-care-plan"), null);
            } catch (OperationsNotFoundException notFound) {
                return new DraftDecision(Kind.CLARIFICATION,
                        "sale_plan.create".equals(proposedTyped.toolName())
                                ? text("agent.draft.active-cattle")
                                : text("agent.draft.active-member"), null);
            }
        }
        if (!(choice instanceof AgentActionDraftChoice.Propose proposed)) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned invalid output");
        }
        if (!delegated && !selfOwner) {
            throw new AppException(ErrorCode.FORBIDDEN, "Owner role required");
        }
        AgentDraftSourcePolicy.ValidatedDraft validated;
        try {
            validated = draftContext != null
                    ? sourcePolicy.validate(prompt, proposed, draftContext)
                    : sourcePolicy.validate(prompt, proposed);
        } catch (AgentDraftSourcePolicy.Rejected rejected) {
            if (rejected.kind() != AgentDraftSourcePolicy.Kind.UNSUPPORTED) {
                var clarification = nextDetail(draftContext, false);
                if (clarification != null) return clarification;
            }
            return rejected.kind() == AgentDraftSourcePolicy.Kind.UNSUPPORTED
                    ? new DraftDecision(Kind.UNSUPPORTED, text("agent.draft.unsupported"), null)
                    : new DraftDecision(Kind.CLARIFICATION,
                            text("agent.draft.confirm-care") + understood(draftContext), null);
        }
        UUID cattleId;
        try {
            cattleId = draftContext != null
                    ? cattleResolver.resolve(farmId, validated.cattleCode(), draftContext)
                    : cattleResolver.resolve(farmId, validated.cattleCode(), prompt);
        } catch (AppException error) {
            if (error.getErrorCode() != ErrorCode.INVALID_INPUT) throw error;
            return new DraftDecision(Kind.CLARIFICATION, text("agent.draft.confirm-cattle"), null);
        }
        CreateRequest request = new CreateRequest(null, cattleId, validated.taskContent(),
                validated.scheduledAt(), validated.priority(), null, validated.durationMinutes());
        return new DraftDecision(Kind.PROPOSAL, text("agent.draft.proposed-care"), request);
    }

    private String previewMessage(ValidatedAction action) {
        if (action.command() instanceof BusinessActionCommand.SalePlan sale) {
            SalePlanDtos.CreateRequest request = sale.payload();
            boolean missingEstimate = request.items().isEmpty() || request.items().stream().anyMatch(
                    item -> item.expectedWeightKg() == null || item.expectedPricePerKg() == null);
            return missingEstimate
                    ? text("agent.draft.proposed-sale-incomplete")
                    : text("agent.draft.proposed-sale");
        }
        if (action.command() instanceof BusinessActionCommand.CareRecord
                || action.command() instanceof BusinessActionCommand.FeedingLog
                || action.command() instanceof BusinessActionCommand.VaccinationRecord
                || action.command() instanceof BusinessActionCommand.GrowthRecord) {
            return text("agent.draft.proposed-record");
        }
        if (action.command() instanceof BusinessActionCommand.CattleMovement) {
            return text("agent.draft.proposed-movement");
        }
        return text("agent.draft.proposed-work");
    }

    private DraftDecision nextDetail(AgentDraftContext context, boolean work) {
        var question = WorkDraftChecks.nextQuestion(context, work);
        if (question == null) return null;
        String prompt = messages.getMessage("agent.draft.work." + question.key(), question.args(), UiLocale.current());
        return new DraftDecision(Kind.CLARIFICATION, prompt, null, null, null, "finish".equals(question.key()));
    }

    private String typedClarification(String toolName) {
        if ("growth_record.create".equals(toolName))
            return text("agent.draft.confirm-growth");
        if ("cattle_movement.create".equals(toolName))
            return text("agent.draft.confirm-movement");
        return "sale_plan.create".equals(toolName)
                ? text("agent.draft.confirm-sale")
                : "care_record.create".equals(toolName) || "feeding_log.create".equals(toolName)
                || "vaccination_record.create".equals(toolName)
                ? text("agent.draft.confirm-record")
                : "work_task.create".equals(toolName)
                ? text("agent.draft.confirm-work")
                : text("agent.draft.confirm-schedule");
    }

    private String missingMessage(AgentActionDraftChoice.MissingField field) {
        if (field == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned invalid output");
        return text("agent.draft.missing." + field.name());
    }

    private String text(String key) { return messages.getMessage(key, null, UiLocale.current()); }

    /** From the third attempt on, a repeated question also says how to leave the loop. */
    private DraftDecision withExit(DraftDecision decision, AgentDraftContext context) {
        if (decision.kind() != Kind.CLARIFICATION || context == null || context.activeTurns().size() < 2) return decision;
        return new DraftDecision(decision.kind(), decision.message() + " " + text("agent.draft.exit-hint"),
                decision.request(), decision.toolName(), decision.action(), decision.awaitsWorkFinish());
    }

    /** Echoes only what the user's own text grounded, so a repeated question shows what was already understood. */
    private String understood(AgentDraftContext context) {
        if (context == null) return "";
        java.util.List<String> parts = new java.util.ArrayList<>();
        var timeline = context.resolveTemporalTimeline();
        if (!timeline.ambiguousOrContradictory()) {
            timeline.distinctDates().forEach(d -> parts.add(d.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))));
            timeline.distinctTimes().forEach(t -> parts.add(t.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))));
        }
        context.toPromptContext().entityHints().forEach(h -> parts.add(h.label()));
        if (parts.isEmpty()) return "";
        return " " + messages.getMessage("agent.draft.understood",
                new Object[]{String.join(", ", parts.stream().limit(6).toList())}, UiLocale.current());
    }
}
