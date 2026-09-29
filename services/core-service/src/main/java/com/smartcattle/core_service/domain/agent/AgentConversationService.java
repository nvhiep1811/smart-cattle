package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.agent.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.AgentDtos.MessageRequest;
import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class AgentConversationService {
    private static final String PLANNER_FAILURE_REPLY =
            "AI Agent hiện không thể xử lý yêu cầu. Vui lòng thử lại sau.";
    private final TenantAccessPolicy access;
    private final AgentConversationRepository conversations;
    private final AgentIntentPlanner planner;
    private final AgentReadTools tools;

    @Transactional
    public Conversation create(UUID farmId) {
        return conversations.create(farmId, user(farmId));
    }

    @Transactional(readOnly = true)
    public Conversation get(UUID farmId, UUID id) {
        return conversations.get(farmId, user(farmId), id);
    }

    public Message send(UUID farmId, UUID conversationId, MessageRequest request) {
        if (request == null || request.content() == null || request.content().isBlank()
                || request.content().length() > 2000 || request.content().indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent message");
        }
        String prompt = request.content().strip();
        if (AgentPromptPrivacyPolicy.containsSensitiveData(prompt)) {
            throw new AppException(ErrorCode.INVALID_INPUT,
                    "Do not include credentials or payment details in agent messages");
        }
        UUID userId = user(farmId);
        conversations.get(farmId, userId, conversationId);

        List<String> history = conversations.recentUserText(farmId, userId, conversationId).stream()
                .filter(message -> !AgentPromptPrivacyPolicy.containsSensitiveData(message)).toList();
        AgentIntent intent;
        try {
            intent = planner.plan(prompt, history);
            if (intent == null || intent.kind() == null) {
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned no safe intent");
            }
        } catch (AppException error) {
            if (error.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE) throw error;
            user(farmId);
            try {
                conversations.saveExchange(farmId, userId, conversationId, prompt,
                        new AgentTurn(ReplyKind.FAILURE, null, PLANNER_FAILURE_REPLY, null, null));
            } catch (DataAccessException persistenceError) {
                log.warn("Could not persist AI Agent planner failure exchange");
            }
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        AgentTurn turn = switch (intent.kind()) {
            case READ -> {
                AgentReadTools.Result result = tools.execute(farmId, intent);
                yield new AgentTurn(ReplyKind.READ, result.toolName(), result.reply(),
                        result.data(), result.sources());
            }
            case ADVICE -> noToolTurn(intent, ReplyKind.ADVICE,
                    "Thông tin chỉ mang tính tham khảo; hãy đối chiếu dữ liệu thực tế. "
                            + "Nếu liên quan sức khỏe bò, hãy tham khảo bác sĩ thú y; "
                            + "tôi không kết luận bệnh hoặc kê thuốc.");
            case CLARIFICATION -> noToolTurn(intent, ReplyKind.CLARIFICATION,
                    "Vui lòng cung cấp " + missingField(intent.missingField()) + " để tôi hỗ trợ chính xác hơn.");
            case UNSUPPORTED -> noToolTurn(intent, ReplyKind.UNSUPPORTED,
                    "Tôi chưa thể thực hiện yêu cầu này. Vui lòng dùng chức năng phù hợp trong ứng dụng.");
            case FAILURE -> throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent planner returned an invalid reply kind");
        };

        user(farmId);
        return conversations.saveExchange(farmId, userId, conversationId, prompt, turn);
    }

    private static AgentTurn noToolTurn(AgentIntent intent, ReplyKind kind, String reply) {
        if (!"none".equals(intent.toolName())) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned an unsafe intent");
        }
        return new AgentTurn(kind, null, reply, null, List.of());
    }

    private static String missingField(String field) {
        return switch (field == null ? "" : field) {
            case "OBJECT" -> "đối tượng (bò, lịch hoặc bản ghi)";
            case "DATE" -> "ngày cụ thể";
            case "TIME" -> "thời gian cụ thể";
            case "SCOPE" -> "phạm vi tra cứu";
            case "QUANTITY" -> "số lượng cụ thể";
            case "RESULT" -> "kết quả đã ghi nhận";
            default -> throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent planner returned an invalid clarification");
        };
    }

    private UUID user(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farmId, false).getUser().getId();
    }
}
