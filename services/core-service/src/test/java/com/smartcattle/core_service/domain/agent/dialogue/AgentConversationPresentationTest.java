package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationSummary;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Map;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.SuggestedAction;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository.StoredMessage;
import tools.jackson.databind.json.JsonMapper;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolOutputPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class AgentConversationPresentationTest {
    @Test void historicalCattleReadDoesNotExposeFinancialOrPrivateFields() {
        var base = conversation(null);
        var message = new Message(
                UUID.randomUUID(), "ASSISTANT", "Read completed", "cattle.get",
                Map.of("id", UUID.randomUUID().toString(), "code", "COW-1",
                        "purchasePrice", 123456, "note", "private"), null, List.of(), base.createdAt());
        var stored = new Conversation(base.id(), base.farmId(), base.createdAt(), base.updatedAt(), List.of(message), null);
        var result = presentation.present(stored, request("en"));
        var data = JsonMapper.builder().build().valueToTree(result.messages().getFirst().data());
        assertThat(data.has("purchasePrice")).isFalse();
        assertThat(data.has("note")).isFalse();
        assertThat(data.path("code").asString()).isEqualTo("COW-1");
    }

    @Test void replayedCattleListUsesTheSameProjectionWithoutChangingItsIdentity() {
        var id = UUID.randomUUID();
        var message = new Message(id, "ASSISTANT", "Read completed", "cattle.list",
                Map.of("items", List.of(Map.of("id", UUID.randomUUID().toString(), "code", "COW-2",
                        "purchasePrice", 99999, "note", "private")), "page", Map.of("totalElements", 1)),
                ReplyKind.READ, List.of(), Instant.EPOCH);
        var result = presentation.present(message);
        var data = JsonMapper.builder().build().valueToTree(result.data());
        assertThat(data.at("/items/0/code").asString()).isEqualTo("COW-2");
        assertThat(data.at("/items/0").has("purchasePrice")).isFalse();
        assertThat(data.at("/items/0").has("note")).isFalse();
        assertThat(data.at("/page/totalElements").asInt()).isEqualTo(1);
        assertThat(result.id()).isEqualTo(id);
        assertThat(result.createdAt()).isEqualTo(Instant.EPOCH);
    }
    private final ResourceBundleMessageSource messages = messages();
    private final AgentConversationPresentation presentation = new AgentConversationPresentation(messages,
            new BusinessToolOutputPolicy(JsonMapper.builder().build()));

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

    @Test void presentStoredReformatsVersionedReadInViewerLocaleAndPreservesLegacyAndAdvice() {
        UUID sourceId = UUID.randomUUID();
        var versionedRead = new StoredMessage(new Message(
                UUID.randomUUID(), "ASSISTANT", "Retrieved cattle profile (COW-9). Please review the returned details.",
                "cattle.get", Map.of("id", UUID.randomUUID().toString(), "code", "COW-9"),
                ReplyKind.READ, List.of(), Instant.EPOCH, new SuggestedAction("work_task.create", sourceId)),
                "en", 1);
        var legacyRead = new StoredMessage(new Message(
                UUID.randomUUID(), "ASSISTANT", "Legacy read intro",
                "cattle.get", Map.of("id", UUID.randomUUID().toString(), "code", "COW-OLD"),
                ReplyKind.READ, List.of(), Instant.EPOCH),
                null, null);
        var advice = new StoredMessage(new Message(
                UUID.randomUUID(), "ASSISTANT", "Original advice text",
                null, Map.of("generation", "GENERATED"), ReplyKind.ADVICE, List.of(), Instant.EPOCH),
                "vi", 1);

        var viOwner = presentation.presentStored(versionedRead, Locale.forLanguageTag("vi"), true);
        var viWorker = presentation.presentStored(versionedRead, Locale.forLanguageTag("vi"), false);
        assertThat(viOwner.content()).isEqualTo("Đã tra cứu hồ sơ bò (COW-9). Vui lòng xem chi tiết trả về.");
        assertThat(viOwner.suggestedAction()).isEqualTo(new SuggestedAction("work_task.create", sourceId));
        assertThat(viWorker.suggestedAction()).isNull();

        assertThat(presentation.presentStored(legacyRead, Locale.forLanguageTag("vi"), true).content())
                .isEqualTo("Legacy read intro");
        assertThat(presentation.presentStored(advice, Locale.ENGLISH, true).content())
                .isEqualTo("Original advice text");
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
