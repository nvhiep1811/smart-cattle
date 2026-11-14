package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceService;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.common.i18n.UiLocale;
import org.springframework.context.MessageSource;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationTitleRequest;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationSummary;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.MessageRequest;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AgentConversationService {
    private final MessageSource messages;
    private final TenantAccessPolicy access;
    private final AgentConversationRepository conversations;
    private final AgentIntentPlanner planner;
    private final AgentReadTools tools;
    private final SubscriptionFeatureGuard features;
    private final AiUsageService usage;
    private final AgentMessagePersistence persistence;
    private final AgentUsageFailures failures;
    private final AgentAdviceService advice;
    private final AgentAdviceSourcePolicy adviceSources;
    private final AiInvocationCoordinator invocations;
    private final FarmCommandGuard commandGuard;
    private final FarmSubscriptionAccess farmLifecycle;

    @Transactional
    public ConversationSummary rename(UUID farmId, UUID id, ConversationTitleRequest request) {
        UUID actor = commandGuard.lock(farmId, false);
        return conversations.rename(farmId, actor, id, AgentConversationTitle.manual(request == null ? null : request.title()));
    }

    @Transactional
    public Conversation create(UUID farmId) {
        UUID actorId = commandGuard.lock(farmId, false);
        farmLifecycle.requireWriteAdmission(farmId);
        features.requireCapability(farmId, Capability.AI_AGENT);
        return conversations.create(farmId, actorId);
    }

    public Conversation get(UUID farmId, UUID id) {
        UUID actor = user(farmId);
        Conversation conversation = conversations.get(farmId, actor, id);
        adviceSources.requireHistoryVisible(farmId, actor, conversation.messages());
        return conversation;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Message> messages(UUID farmId, UUID id, int page, int size) {
        UUID actor = user(farmId);
        // Conversation capacity is 100; keep the shared 50-item paging policy unchanged elsewhere.
        if (page < 0 || size < 1 || size > 100) throw new AppException(ErrorCode.INVALID_INPUT);
        conversations.requireOwned(farmId, actor, id);
        List<Message> rows = conversations.listMessages(farmId, actor, id, size, (long) page * size);
        adviceSources.requireHistoryVisible(farmId, actor, rows);
        return PageResponse.of(rows, page, size, conversations.countMessages(farmId, actor, id));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<ConversationSummary> list(UUID farmId, int page, int size) {
        UUID actor = user(farmId);
        PageResponse.validate(page, size);
        return PageResponse.of(conversations.list(farmId, actor, size, (long) page * size), page, size,
                conversations.count(farmId, actor));
    }

    public Message send(UUID farmId, UUID conversationId, MessageRequest request, String requestKey) {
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
        var admission = usage.admit(new AiRequest(farmId, userId, AiOperationKind.AGENT_MESSAGE,
                conversationId, requestKey, AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversationId, prompt)));
        if (admission instanceof Replay replay) return persistence.replay(farmId, userId, conversationId, replay.result());
        AiAdmissionHandle handle = AgentUsageFailures.accepted(admission);
        AiFailureEvidence evidence = AiFailureEvidence.NO_DISPATCH;
        boolean plannerFinished = false;
        try {
            conversations.requireRoomForExchange(farmId, userId, conversationId);
            var invocation = invocations.begin(farmId, userId);
            if (!usage.dispatch(handle)) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            List<String> history = conversations.recentUserText(farmId, userId, conversationId).stream()
                    .filter(message -> !AgentPromptPrivacyPolicy.containsSensitiveData(message)).toList();
            invocations.requireCurrent(invocation, null);
            evidence = AiFailureEvidence.UNKNOWN;
            AgentIntent intent = planner.plan(invocation, prompt, history);
            evidence = AiFailureEvidence.COMPLETE_NO_RESULT;
            if (intent == null || intent.kind() == null) {
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned no safe intent");
            }
            plannerFinished = true;
            AgentTurn turn;
            if (intent.kind() == ReplyKind.ADVICE) {
                var context = advice.prepare(farmId, userId, intent);
                // Planner already dispatched. Generator NO_DISPATCH cannot erase that evidence;
                // if result finalization fails after a possible second call, retain UNKNOWN.
                evidence = AiFailureEvidence.UNKNOWN;
                invocations.requireCurrent(invocation, null);
                var result = advice.generate(invocation, prompt, LocaleContextHolder.getLocale().getLanguage(), context);
                turn = new AgentTurn(ReplyKind.ADVICE, null, result.content(), result.data(), result.sources());
            } else turn = turn(farmId, intent);
            user(farmId);
            invocations.requireCurrent(invocation, null);
            return persistence.complete(handle, conversationId, prompt, turn, invocation);
        } catch (RuntimeException error) {
            Runnable history = plannerFinished ? null : () -> conversations.saveExchange(
                    farmId, userId, conversationId, prompt,
                    new AgentTurn(ReplyKind.FAILURE, null, text("agent.reply.failure"), null, null));
            throw failures.settle(handle, error, evidence, history);
        }
    }

    private AgentTurn turn(UUID farmId, AgentIntent intent) {
        return switch (intent.kind()) {
            case READ -> {
                BusinessReadOperations.Result result = tools.execute(farmId, intent);
                yield new AgentTurn(ReplyKind.READ, result.toolName(), text("agent.reply.read"),
                        result.data(), result.sources());
            }
            case ADVICE -> throw new IllegalStateException("Advice requires grounded orchestration");
            case CLARIFICATION -> noToolTurn(intent, ReplyKind.CLARIFICATION,
                    text("agent.reply.clarification", missingField(intent.missingField())));
            case UNSUPPORTED -> noToolTurn(intent, ReplyKind.UNSUPPORTED,
                    text("agent.reply.unsupported"));
            case FAILURE -> throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent planner returned an invalid reply kind");
        };

    }

    private static AgentTurn noToolTurn(AgentIntent intent, ReplyKind kind, String reply) {
        if (!"none".equals(intent.toolName())) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned an unsafe intent");
        }
        return new AgentTurn(kind, null, reply, null, List.of());
    }

    private String missingField(String field) {
        return switch (field == null ? "" : field) {
            case "OBJECT", "DATE", "TIME", "SCOPE", "QUANTITY", "RESULT" -> text("agent.missing." + field);
            default -> throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent planner returned an invalid clarification");
        };
    }

    private String text(String key, Object... arguments) {
        return messages.getMessage(key, arguments, UiLocale.current());
    }

    private UUID user(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farmId, false).getUser().getId();
    }
}
