package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationSummary;
import jakarta.servlet.http.HttpServletRequest;
import com.smartcattle.core_service.common.i18n.UiLocale;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/** Localizes unset titles only, without changing persistence or application-wide locale policy. */
@Component
@RequiredArgsConstructor
final class AgentConversationPresentation {
    private final MessageSource messages;

    Conversation present(Conversation conversation, HttpServletRequest request) {
        return new Conversation(conversation.id(), conversation.farmId(), conversation.createdAt(),
                conversation.updatedAt(), conversation.messages(), title(conversation.title(), locale(request)));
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
