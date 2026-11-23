package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.i18n.UiLocale;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository.StoredReplay;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.UUID;

/** SQL-only result finalization; callers must finish provider/read-tool work beforehand. */
@Service
public class AgentMessagePersistence {
    private final AiUsageService usage;
    private final AgentConversationRepository conversations;
    private final AgentAdviceSourcePolicy adviceSources;
    private final AiInvocationCoordinator invocations;
    private final AgentConversationPresentation presentation;

    @Autowired
    AgentMessagePersistence(AiUsageService usage,
                            AgentConversationRepository conversations,
                            AgentAdviceSourcePolicy adviceSources,
                            AiInvocationCoordinator invocations,
                            AgentConversationPresentation presentation) {
        this.usage = usage;
        this.conversations = conversations;
        this.adviceSources = adviceSources;
        this.invocations = invocations;
        this.presentation = presentation;
    }

    protected AgentMessagePersistence(AiUsageService usage,
                                      AgentConversationRepository conversations,
                                      AgentAdviceSourcePolicy adviceSources,
                                      AiInvocationCoordinator invocations) {
        this(usage, conversations, adviceSources, invocations, defaultPresentation());
    }

    private static AgentConversationPresentation defaultPresentation() {
        var bundle = new ResourceBundleMessageSource();
        bundle.setBasename("messages");
        bundle.setDefaultEncoding("UTF-8");
        bundle.setFallbackToSystemLocale(false);
        return new AgentConversationPresentation(bundle, result -> result);
    }

    public Message complete(AiAdmissionHandle handle, UUID conversationId, String normalizedPrompt, AgentTurn turn, AiInvocationContext invocation) {
        if (handle == null) throw new AppException(ErrorCode.INVALID_INPUT);
        if (invocation == null || !handle.farmId().equals(invocation.farmId()) || !handle.actorId().equals(invocation.actorId()))
            throw new AppException(ErrorCode.FORBIDDEN);
        return usage.complete(handle, () -> invocations.lockForCompletion(invocation), () -> {
            invocations.fenceCompletion(invocation);
            if (turn.kind() == ReplyKind.READ)
                adviceSources.requireReadVisibleInTransaction(handle.farmId(), handle.actorId(), turn.toolName(), turn.data(), turn.sources());
            else if (turn.kind() == ReplyKind.ADVICE && turn.data() != null)
                adviceSources.requireVisibleInTransaction(handle.farmId(), handle.actorId(),
                        adviceSources.decode(turn.data()), turn.sources());
            Message message = conversations.saveExchange(handle.farmId(), handle.actorId(),
                    conversationId, normalizedPrompt, turn);
            return new AiCompletion<>(message,
                    new AiResultRef(AiOperationKind.AGENT_MESSAGE, message.id(), null, null, null));
        });
    }

    public Message replay(UUID farmId, UUID actorId, UUID conversationId, AiResultRef result) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User user) || !user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (!user.getId().equals(actorId)) throw new AppException(ErrorCode.FORBIDDEN);
        if (result == null || result.kind() != AiOperationKind.AGENT_MESSAGE || result.resourceId() == null
                || result.draftKind() != null || result.safeDraftMessage() != null || result.proposalId() != null) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        StoredReplay replayed = conversations.getStoredReplay(farmId, actorId, conversationId, result.resourceId());
        Message message = replayed.stored().message();
        if (message.kind() == ReplyKind.READ)
            adviceSources.requireReadVisible(farmId, actorId, message.toolName(), message.data(), message.sources());
        else if (message.kind() == ReplyKind.ADVICE && message.data() != null)
            adviceSources.requireVisible(farmId, actorId, adviceSources.decode(message.data()), message.sources());
        Locale replayLocale = replayed.stored().replyLocale() == null
                ? UiLocale.DEFAULT_FALLBACK
                : UiLocale.bundleLocale(UiLocale.parseBcp47Tag(replayed.stored().replyLocale()).orElse(UiLocale.DEFAULT_FALLBACK));
        return presentation.presentStored(replayed.stored(), replayLocale, replayed.activeOwner());
    }
}
