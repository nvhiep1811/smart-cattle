package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationSummary;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import jakarta.servlet.http.HttpServletRequest;
import com.smartcattle.core_service.common.i18n.UiLocale;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/** Localizes titles and minimizes read snapshots, including historical/replayed results. */
@Component
@RequiredArgsConstructor
final class AgentConversationPresentation {
    private final MessageSource messages;
    private final BusinessReadProjection projection;

    Conversation present(Conversation conversation, HttpServletRequest request) {
        return new Conversation(conversation.id(), conversation.farmId(), conversation.createdAt(),
                conversation.updatedAt(), conversation.messages().stream().map(this::present).toList(), title(conversation.title(), locale(request)));
    }

    Message present(Message message) {
        // Old read snapshots predate reply_kind. Never interpret advice/proposal payloads as reads.
        if (message.data() == null || message.toolName() == null
                || message.kind() != null && message.kind() != ReplyKind.READ) return message;
        var result = projection.project(new Result(message.toolName(), message.content(), message.data(), message.sources()));
        return new Message(message.id(), message.role(), message.content(), message.toolName(), result.data(),
                message.kind(), message.sources(), message.createdAt());
    }

    PageResponse<ConversationSummary> present(PageResponse<ConversationSummary> page, HttpServletRequest request) {
        Locale locale = locale(request);
        return new PageResponse<>(page.items().stream().map(value -> new ConversationSummary(
                value.id(), value.farmId(), value.createdAt(), value.updatedAt(), title(value.title(), locale))).toList(), page.page());
    }

    private String title(String storedTitle, Locale locale) {
        return storedTitle != null ? storedTitle : messages.getMessage("agent.conversation.default-title", null, locale);
    }

    private Locale locale(HttpServletRequest request) {
        return UiLocale.from(request);
    }
}
