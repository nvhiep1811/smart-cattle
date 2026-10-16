package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.DraftDecision;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.DraftResponse;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.Kind;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import com.smartcattle.core_service.domain.agent.AgentActionToolRegistry.ValidatedAction;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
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
    private final AgentActionToolRegistry registry;
    private final JsonMapper json;
    private final AiUsageService usage;
    private final AgentUsageFailures failures;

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
        if (content == null || content.isBlank() || content.length() > 2000 || content.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent message");
        }
        String prompt = content.strip();
        if (AgentPromptPrivacyPolicy.containsSensitiveData(prompt)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Do not include credentials or payment details in agent messages");
        }
        UUID actorId = proposals.actor(farmId);
        conversations.get(farmId, actorId, conversationId);
        var result = usage.admit(new AiRequest(farmId, actorId, AiOperationKind.AGENT_DRAFT,
                conversationId, requestKey, AiRequestFingerprint.agent(AiOperationKind.AGENT_DRAFT, conversationId, prompt)));
        if (result instanceof Replay replay) return persistence.replay(farmId, actorId, conversationId, replay.result());
        AiAdmissionHandle handle = AgentUsageFailures.accepted(result);
        Admission admission = new Admission(farmId, actorId, conversationId);
        AiFailureEvidence evidence = AiFailureEvidence.NO_DISPATCH;
        boolean plannerFinished = false;
        try {
            if (!usage.dispatch(handle)) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            evidence = AiFailureEvidence.UNKNOWN;
            AgentActionDraftChoice choice = planner.plan(prompt);
            evidence = AiFailureEvidence.COMPLETE_NO_RESULT;
            plannerFinished = true;
            reauthorize(farmId, actorId, conversationId);
            return persistence.complete(handle, farmId, actorId, conversationId, prompt,
                    decide(farmId, actorId, prompt, choice), admission);
        } catch (RuntimeException error) {
            Runnable history = plannerFinished ? null : () -> persistence.persistFailureExchange(
                    farmId, actorId, conversationId, prompt);
            throw failures.settle(handle, error, evidence, history);
        }
    }

    private void reauthorize(UUID farmId, UUID actorId, UUID conversationId) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        conversations.get(farmId, actorId, conversationId);
    }

    private DraftDecision decide(UUID farmId, UUID actorId, String prompt, AgentActionDraftChoice choice) {
        if (choice instanceof AgentActionDraftChoice.NoAction noAction) {
            if (noAction.reason() == AgentActionDraftChoice.Reason.UNSUPPORTED) {
                return new DraftDecision(Kind.UNSUPPORTED, "Yêu cầu này chưa được hỗ trợ.", null);
            }
            return new DraftDecision(Kind.CLARIFICATION, missingMessage(noAction.missingField()), null);
        }
        if (choice instanceof AgentActionDraftChoice.ProposeTyped proposedTyped) {
            try {
                ValidatedAction action = registry.validateDraft(farmId, actorId, proposedTyped.toolName(),
                        json.readTree(proposedTyped.candidate().toString()), prompt);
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
        if (action.command() instanceof AgentActionCommand.SalePlan sale) {
            SalePlanDtos.CreateRequest request = sale.payload();
            boolean missingEstimate = request.items().isEmpty() || request.items().stream().anyMatch(
                    item -> item.expectedWeightKg() == null || item.expectedPricePerKg() == null);
            return missingEstimate
                    ? "Đã tạo đề xuất kế hoạch xuất bán; chưa thể ước tính doanh thu vì thiếu khối lượng hoặc đơn giá."
                    : "Đã tạo đề xuất kế hoạch xuất bán; vui lòng kiểm tra và xác nhận.";
        }
        if (action.command() instanceof AgentActionCommand.CareRecord
                || action.command() instanceof AgentActionCommand.FeedingLog
                || action.command() instanceof AgentActionCommand.VaccinationRecord) {
            return "Đã tạo đề xuất bản ghi thực tế; vui lòng kiểm tra và xác nhận.";
        }
        return "Đã tạo đề xuất công việc; vui lòng kiểm tra và xác nhận.";
    }

    private String typedClarification(String toolName) {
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
