package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.i18n.UiLocale;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationSummary;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.SuggestedAction;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository.StoredMessage;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Localizes titles, safe READ summaries, and role-checked action hints across history and replay. */
@Component
final class AgentConversationPresentation {
    private final MessageSource messages;
    private final BusinessReadProjection projection;
    private final AgentReadPresentation readPresentation;

    AgentConversationPresentation(MessageSource messages, BusinessReadProjection projection) {
        this(messages, projection, new AgentReadPresentation(messages, projection));
    }

    @Autowired
    AgentConversationPresentation(MessageSource messages,
                                  BusinessReadProjection projection,
                                  AgentReadPresentation readPresentation) {
        this.messages = messages;
        this.projection = projection;
        this.readPresentation = readPresentation;
    }

    Conversation present(Conversation conversation, HttpServletRequest request) {
        return present(conversation, locale(request));
    }

    Conversation present(Conversation conversation, Locale locale) {
        Locale resolved = UiLocale.bundleLocale(locale);
        return new Conversation(conversation.id(), conversation.farmId(), conversation.createdAt(),
                conversation.updatedAt(), conversation.messages().stream().map(this::present).toList(),
                title(conversation.title(), resolved));
    }

    Result minimize(Result result, boolean owner) {
        if (result == null || result.data() == null || result.toolName() == null) return result;
        return projection.project(result, owner);
    }

    Result withAvailabilityWindow(Result result, String from, String to, UUID viewer) {
        if (!(result.data() instanceof Map<?, ?> page)) return result;
        return new Result(result.toolName(), result.reply(), Map.of(
                "items", page.get("items"), "page", page.get("page"),
                "windowFrom", from, "windowTo", to, "viewerMembershipId", viewer.toString()), result.sources());
    }

    Message present(Message message) {
        // Old read snapshots predate reply_kind. Never interpret advice/proposal payloads as reads.
        if (message.data() == null || message.toolName() == null
                || message.kind() != null && message.kind() != ReplyKind.READ) return message;
        var result = projection.project(new Result(message.toolName(), message.content(), message.data(), message.sources()));
        return new Message(message.id(), message.role(), message.content(), message.toolName(), result.data(),
                message.kind(), message.sources(), message.createdAt(), message.suggestedAction(), message.answered());
    }

    Message presentStored(StoredMessage stored, Locale locale, boolean activeOwner) {
        Message message = stored.message();
        if (message.data() == null || message.toolName() == null
                || (message.kind() != null && message.kind() != ReplyKind.READ)) {
            return message.suggestedAction() == null
                    ? message
                    : new Message(message.id(), message.role(), message.content(), message.toolName(),
                            message.data(), message.kind(), message.sources(), message.createdAt(), null,
                            message.answered());
        }
        Result projected = projection.project(new Result(
                message.toolName(), message.content(), message.data(), message.sources()), activeOwner);
        // A composed answer keeps its text; only template summaries are written again in the viewer's language.
        boolean formattedRead = message.kind() == ReplyKind.READ && stored.presentationVersion() != null
                && stored.presentationVersion() != AgentReadPresentation.COMPOSED_VERSION;
        String content = formattedRead
                ? readPresentation.format(projected, UiLocale.bundleLocale(locale))
                : message.content();
        SuggestedAction suggested = formattedRead && allowedSuggestion(message.suggestedAction(), activeOwner)
                ? message.suggestedAction()
                : null;
        return new Message(message.id(), message.role(), content, message.toolName(), projected.data(),
                message.kind(), message.sources(), message.createdAt(), suggested, message.answered());
    }

    PageResponse<ConversationSummary> present(PageResponse<ConversationSummary> page, HttpServletRequest request) {
        return present(page, locale(request));
    }

    PageResponse<ConversationSummary> present(PageResponse<ConversationSummary> page, Locale locale) {
        Locale resolved = UiLocale.bundleLocale(locale);
        return new PageResponse<>(page.items().stream().map(value -> new ConversationSummary(
                value.id(), value.farmId(), value.createdAt(), value.updatedAt(),
                title(value.title(), resolved))).toList(), page.page());
    }

    private static boolean allowedSuggestion(SuggestedAction action, boolean activeOwner) {
        return action != null && action.toolName() != null && action.sourceMessageId() != null
                && AgentProposalToolRoles.toolsFor(activeOwner).contains(action.toolName());
    }

    private String title(String storedTitle, Locale locale) {
        return storedTitle != null ? storedTitle : messages.getMessage("agent.conversation.default-title", null, locale);
    }

    private Locale locale(HttpServletRequest request) {
        return UiLocale.from(request);
    }
}
