package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationSummary;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class AgentConversationPresentationTest {
    private final ResourceBundleMessageSource messages = messages();
    private final AgentConversationPresentation presentation = new AgentConversationPresentation(messages);

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "|Conversation", "''|Conversation", "fr|Conversation", "*|Conversation",
            "fr-FR, *;q=0.5|Conversation", "not_a_language|Conversation", "en;q=oops|Conversation",
            "en-US|Conversation", "de, en-GB;q=0.8|Conversation", "vi|Cuộc trò chuyện",
            "vi-VN|Cuộc trò chuyện", "en;q=0.5, vi;q=1|Cuộc trò chuyện",
            "vi;q=0, en;q=0.7|Conversation"
    })
    void clientLanguageSelectsOnlyTheUntitledDisplayFallback(String language, String expected) {
        var request = request(language);
        var conversation = conversation(null);
        var summary = new ConversationSummary(conversation.id(), conversation.farmId(),
                conversation.createdAt(), conversation.updatedAt(), null);
        var page = PageResponse.of(List.of(summary), 2, 1, 3);

        var detail = presentation.present(conversation, request);
        var result = presentation.present(page, request);

        assertThat(detail.title()).isEqualTo(expected);
        assertThat(result.items().getFirst().title()).isEqualTo(expected);
        assertThat(detail.id()).isEqualTo(conversation.id());
        assertThat(detail.farmId()).isEqualTo(conversation.farmId());
        assertThat(detail.createdAt()).isEqualTo(conversation.createdAt());
        assertThat(detail.updatedAt()).isEqualTo(conversation.updatedAt());
        assertThat(detail.messages()).isEqualTo(conversation.messages());
        assertThat(result.page()).isEqualTo(page.page());
        assertThat(conversation.title()).isNull();
        assertThat(page.items().getFirst().title()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Cuộc trò chuyện", "Conversation", "Theo dõi đàn bò", "Track cattle growth"})
    void storedUserContentIsNeverTranslatedOrMistakenForAFallback(String storedTitle) {
        for (String language : List.of("vi", "en", "fr")) {
            var conversation = conversation(storedTitle);
            assertThat(presentation.present(conversation, request(language)).title()).isEqualTo(storedTitle);
        }
    }

    @Test void baseBundleUsesEnglishWithoutALocaleSpecificTranslation() {
        assertThat(messages.getMessage("agent.conversation.default-title", null, Locale.ROOT)).isEqualTo("Conversation");
    }

    private static ResourceBundleMessageSource messages() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }

    private static MockHttpServletRequest request(String language) {
        var request = new MockHttpServletRequest();
        if (language != null) request.addHeader("Accept-Language", language);
        return request;
    }

    private static Conversation conversation(String title) {
        return new Conversation(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-10-01T00:00:00Z"),
                Instant.parse("2026-10-02T00:00:00Z"), List.of(), title);
    }
}
