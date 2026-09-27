package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.DraftDecision;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.DraftResponse;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.Kind;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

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

    public DraftResponse draft(UUID farmId, UUID conversationId, String content) {
        if (content == null || content.isBlank() || content.length() > 2000 || content.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent message");
        }
        String prompt = content.strip();
        UUID actorId = proposals.owner(farmId);
        conversations.get(farmId, actorId, conversationId);
        AgentActionDraftChoice choice;
        try {
            choice = planner.plan(prompt);
        } catch (AppException error) {
            if (error.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE) throw error;
            reauthorize(farmId, actorId, conversationId);
            try {
                persistence.persistFailureExchange(farmId, actorId, conversationId, prompt);
            } catch (RuntimeException persistenceError) {
                if (persistenceError instanceof AgentConversationNotFoundException
                        || persistenceError instanceof AppException appError
                        && appError.getErrorCode() == ErrorCode.FORBIDDEN) throw persistenceError;
            }
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner is temporarily unavailable");
        }
        reauthorize(farmId, actorId, conversationId);
        return persistence.persist(farmId, actorId, conversationId, prompt, decide(farmId, prompt, choice));
    }

    private void reauthorize(UUID farmId, UUID actorId, UUID conversationId) {
        if (!actorId.equals(proposals.owner(farmId))) throw new AgentConversationNotFoundException();
        conversations.get(farmId, actorId, conversationId);
    }

    private DraftDecision decide(UUID farmId, String prompt, AgentActionDraftChoice choice) {
        if (choice instanceof AgentActionDraftChoice.NoAction noAction) {
            if (noAction.reason() == AgentActionDraftChoice.Reason.UNSUPPORTED) {
                return new DraftDecision(Kind.UNSUPPORTED, "Yêu cầu này chưa được hỗ trợ.", null);
            }
            return new DraftDecision(Kind.CLARIFICATION, missingMessage(noAction.missingField()), null);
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
                    : new DraftDecision(Kind.CLARIFICATION, "Vui lòng xác nhận lại mã bò và ngày giờ chăm sóc.", null);
        }
        UUID cattleId;
        try {
            cattleId = cattleResolver.resolve(farmId, validated.cattleCode(), prompt);
        } catch (AppException error) {
            if (error.getErrorCode() != ErrorCode.INVALID_INPUT) throw error;
            return new DraftDecision(Kind.CLARIFICATION, "Vui lòng xác nhận lại mã bò trong trang trại.", null);
        }
        CreateRequest request = new CreateRequest(null, cattleId, validated.taskContent(),
                validated.scheduledAt(), validated.priority(), null);
        return new DraftDecision(Kind.PROPOSAL, "Đã tạo đề xuất lịch chăm sóc; vui lòng kiểm tra và xác nhận.", request);
    }

    private String missingMessage(AgentActionDraftChoice.MissingField field) {
        if (field == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned invalid output");
        return switch (field) {
            case CATTLE_CODE -> "Vui lòng cho biết mã bò cần chăm sóc.";
            case SCHEDULED_AT -> "Vui lòng cho biết ngày, năm và giờ chăm sóc cụ thể.";
            case TASK_CONTENT -> "Vui lòng mô tả việc chăm sóc cần thực hiện.";
            case MULTIPLE -> "Vui lòng chọn một bò và một lịch chăm sóc cụ thể.";
        };
    }
}
