package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;

import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts;

import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;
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
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AgentActionDraftService {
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
        return run(farmId, conversationId, content, requestKey, null,
                result -> persistence.replay(farmId, proposals.actor(farmId), conversationId, result),
                (handle, prompt, decision, admission, invocation) ->
                        persistence.complete(handle, farmId, handle.actorId(), conversationId, prompt, decision, admission, invocation));
    }

    public DelegatedProposalDtos.DraftResponse draftDelegated(UUID farmId, UUID conversationId, String content, String requestKey) {
        validateContent(content);
        if (!delegatedProperties.creationEnabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        var requester = delegatedAuthorization.requireAgentRequester(farmId, conversationId);
        return run(farmId, conversationId, content, requestKey, requester,
                result -> persistence.replayDelegated(farmId, requester.userId(), conversationId, result),
                (handle, prompt, decision, admission, invocation) -> persistence.completeDelegated(handle, farmId, requester.userId(),
                        conversationId, prompt, decision, admission, requester, () -> invocations.requireCurrent(invocation, null)));
    }

    @FunctionalInterface
    private interface Completion<T> {
        T complete(AiAdmissionHandle handle, String prompt, DraftDecision decision, Admission admission, AiInvocationContext invocation);
    }

    private <T> T run(UUID farmId, UUID conversationId, String content, String requestKey, RequesterSnapshot requester,
                      Function<AiResultRef, T> replayResult, Completion<T> completion) {
        validateContent(content);
        String prompt = content.strip();
        UUID actorId = proposals.actor(farmId);
        conversations.get(farmId, actorId, conversationId);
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
            var invocation = invocations.begin(farmId, actorId);
            if (!usage.dispatch(handle)) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            invocations.requireCurrent(invocation, null);
            evidence = AiFailureEvidence.UNKNOWN;
            AgentActionDraftChoice choice = planner.plan(invocation, prompt);
            evidence = AiFailureEvidence.COMPLETE_NO_RESULT;
            plannerFinished = true;
            reauthorize(farmId, actorId, conversationId);
            if (requester != null) delegatedAuthorization.requireCurrent(requester);
            invocations.requireCurrent(invocation, null);
            return completion.complete(handle, prompt, decide(farmId, actorId, prompt, choice, requester), admission,
                    invocation);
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

    private void reauthorize(UUID farmId, UUID actorId, UUID conversationId) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        conversations.get(farmId, actorId, conversationId);
    }

    private ValidatedAction validateDraft(UUID farmId, UUID actorId, String toolName,
            JsonNode payload, String sourceText) {
        if (!("work_task.create".equals(toolName) || "feeding_schedule.create".equals(toolName)
                || "vaccination_schedule.create".equals(toolName) || "sale_plan.create".equals(toolName)
                || "care_record.create".equals(toolName) || "feeding_log.create".equals(toolName)
                || "vaccination_record.create".equals(toolName) || CattleActionPayloads.supports(toolName))
                || payload == null || !payload.isObject())
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action draft tool is not enabled yet");
        try {
            sourcePolicy.validateTyped(sourceText, new AgentActionDraftChoice.ProposeTyped(
                    toolName, providerJson.readTree(payload.toString())));
        } catch (JsonProcessingException exception) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action draft is invalid");
        }
        // Transactional business validation still owns eligibility locks, after source grounding.
        return registry.validateStored(farmId, actorId, toolName, payload);
    }

    private DraftDecision decide(UUID farmId, UUID actorId, String prompt, AgentActionDraftChoice choice, RequesterSnapshot requester) {
        if (choice instanceof AgentActionDraftChoice.NoAction noAction) {
            if (noAction.reason() == AgentActionDraftChoice.Reason.UNSUPPORTED) {
                return new DraftDecision(Kind.UNSUPPORTED, "Yêu cầu này chưa được hỗ trợ.", null);
            }
            return new DraftDecision(Kind.CLARIFICATION, missingMessage(noAction.missingField()), null);
        }
        if (choice instanceof AgentActionDraftChoice.ProposeTyped proposedTyped) {
            try {
                ValidatedAction action;
                if (requester == null) action = validateDraft(farmId, actorId, proposedTyped.toolName(),
                        json.readTree(proposedTyped.candidate().toString()), prompt);
                else {
                    sourcePolicy.validateTyped(prompt, proposedTyped);
                    action = delegatedPolicy.validateForProposal(requester, proposedTyped.toolName(), json.readTree(proposedTyped.candidate().toString()));
                }
                return new DraftDecision(Kind.PROPOSAL,
                        previewMessage(action),
                        null, proposedTyped.toolName(), action);
            } catch (AgentDraftSourcePolicy.Rejected rejected) {
                return rejected.kind() == AgentDraftSourcePolicy.Kind.UNSUPPORTED
                        ? new DraftDecision(Kind.UNSUPPORTED, "Yêu cầu này chưa được hỗ trợ.", null)
                        : new DraftDecision(Kind.CLARIFICATION,
                                typedClarification(proposedTyped.toolName()), null);
            } catch (OperationsNotFoundException notFound) {
                return new DraftDecision(Kind.CLARIFICATION,
                        "sale_plan.create".equals(proposedTyped.toolName())
                                ? "Vui lòng chọn bò còn hoạt động thuộc trang trại này."
                                : "Vui lòng chọn thành viên đang hoạt động trong trang trại.", null);
            }
        }
        if (!(choice instanceof AgentActionDraftChoice.Propose proposed)) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned invalid output");
        }
        AgentDraftSourcePolicy.ValidatedDraft validated;
        try {
            validated = sourcePolicy.validate(prompt, proposed);
        } catch (AgentDraftSourcePolicy.Rejected rejected) {
            return rejected.kind() == AgentDraftSourcePolicy.Kind.UNSUPPORTED
                    ? new DraftDecision(Kind.UNSUPPORTED, "Yêu cầu này chưa được hỗ trợ.", null)
                    : new DraftDecision(Kind.CLARIFICATION, "Vui lòng xác nhận mã bò, ngày giờ và thời lượng chăm sóc (số phút).", null);
        }
        UUID cattleId;
        try {
            cattleId = cattleResolver.resolve(farmId, validated.cattleCode(), prompt);
        } catch (AppException error) {
            if (error.getErrorCode() != ErrorCode.INVALID_INPUT) throw error;
            return new DraftDecision(Kind.CLARIFICATION, "Vui lòng xác nhận lại mã bò trong trang trại.", null);
        }
        CreateRequest request = new CreateRequest(null, cattleId, validated.taskContent(),
                validated.scheduledAt(), validated.priority(), null, validated.durationMinutes());
        return new DraftDecision(Kind.PROPOSAL, "Đã tạo đề xuất lịch chăm sóc; vui lòng kiểm tra và xác nhận.", request);
    }

    private String previewMessage(ValidatedAction action) {
        if (action.command() instanceof BusinessActionCommand.SalePlan sale) {
            SalePlanDtos.CreateRequest request = sale.payload();
            boolean missingEstimate = request.items().isEmpty() || request.items().stream().anyMatch(
                    item -> item.expectedWeightKg() == null || item.expectedPricePerKg() == null);
            return missingEstimate
                    ? "Đã tạo đề xuất kế hoạch xuất bán; chưa thể ước tính doanh thu vì thiếu khối lượng hoặc đơn giá."
                    : "Đã tạo đề xuất kế hoạch xuất bán; vui lòng kiểm tra và xác nhận.";
        }
        if (action.command() instanceof BusinessActionCommand.CareRecord
                || action.command() instanceof BusinessActionCommand.FeedingLog
                || action.command() instanceof BusinessActionCommand.VaccinationRecord
                || action.command() instanceof BusinessActionCommand.GrowthRecord) {
            return "Đã tạo đề xuất bản ghi thực tế; vui lòng kiểm tra và xác nhận.";
        }
        if (action.command() instanceof BusinessActionCommand.CattleMovement) {
            return "Đã tạo đề xuất điều chuyển bò; vui lòng kiểm tra chuồng hiện tại, chuồng đích và xác nhận.";
        }
        return "Đã tạo đề xuất công việc; vui lòng kiểm tra và xác nhận.";
    }

    private String typedClarification(String toolName) {
        if ("growth_record.create".equals(toolName))
            return "Vui lòng xác nhận bò, ngày giờ cân cụ thể và khối lượng đã đo bằng kg.";
        if ("cattle_movement.create".equals(toolName))
            return "Vui lòng xác nhận bò, chuồng đích, ngày giờ điều chuyển cụ thể và lý do.";
        return "sale_plan.create".equals(toolName)
                ? "Vui lòng xác nhận tên kế hoạch, ngày dự kiến và danh sách bò; giá, khối lượng nếu có."
                : "care_record.create".equals(toolName) || "feeding_log.create".equals(toolName)
                || "vaccination_record.create".equals(toolName)
                ? "Vui lòng xác nhận đối tượng, thời điểm và kết quả thực tế đã quan sát."
                : "work_task.create".equals(toolName)
                ? "Vui lòng xác nhận nội dung, người nhận, giờ bắt đầu, giờ kết thúc dự kiến (busyUntil) và hạn hoàn thành (dueAt)."
                : "Vui lòng xác nhận nội dung, người nhận, ngày giờ bắt đầu và thời lượng thực hiện (số phút).";
    }

    private String missingMessage(AgentActionDraftChoice.MissingField field) {
        if (field == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned invalid output");
        return switch (field) {
            case CATTLE_CODE -> "Vui lòng cho biết mã bò cần chăm sóc.";
            case SCHEDULED_AT -> "Vui lòng cho biết ngày, năm và giờ chăm sóc cụ thể.";
            case TASK_CONTENT -> "Vui lòng mô tả việc chăm sóc cần thực hiện.";
            case MULTIPLE -> "Vui lòng chọn một bò và một lịch chăm sóc cụ thể.";
            case DURATION_MINUTES -> "Vui lòng cho biết thời lượng thực hiện, từ 1 đến 1440 phút.";
            case BUSY_UNTIL -> "Vui lòng cho biết ngày giờ kết thúc dự kiến; khác với hạn hoàn thành.";
            case SCHEDULED_TIME -> "Vui lòng cho biết giờ bắt đầu tiêm phòng cụ thể.";
        };
    }
}
