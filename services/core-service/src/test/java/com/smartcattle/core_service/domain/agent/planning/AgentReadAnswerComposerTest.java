package com.smartcattle.core_service.domain.agent.planning;

import java.util.Locale;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** The READ answer lock: only the server's values reach the user, written in by the server. */
class AgentReadAnswerComposerTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Locale vi = Locale.forLanguageTag("vi");

    private java.util.List<AgentReadAnswerComposer.Fact> facts() {
        var data = JSON.readTree("""
                {"batchId":"5d974210-def9-4fdb-9d9c-1fc32b0a7798","batchName":"Lô FCR chuẩn",
                 "fcr":{"fcr":9.090909,"totalFeedKg":250,"totalGainKg":27.5,"reasons":[]},
                 "feeding":{"recordedFeedCost":3125000}}""");
        return AgentReadAnswerComposer.facts(data, vi);
    }

    @Test void factsLeaveOutIdsAndWriteNumbersTheVietnameseWay() {
        var facts = facts();
        assertThat(facts).extracting(AgentReadAnswerComposer.Fact::path)
                .containsExactly("batchName", "fcr.fcr", "fcr.totalFeedKg", "fcr.totalGainKg", "feeding.recordedFeedCost");
        assertThat(facts.get(1).value()).isEqualTo("9,09");
        assertThat(facts.get(4).value()).isEqualTo("3.125.000");
    }

    @Test void placeholdersBecomeTheServersValues() {
        var answer = AgentReadAnswerComposer.render(
                "{\"paragraphs\":[\"FCR của {{F1}} là {{F2}}: {{F3}} kg cám cho {{F4}} kg tăng.\"]}", facts());
        assertThat(answer).contains("FCR của Lô FCR chuẩn là 9,09: 250 kg cám cho 27,5 kg tăng.");
    }

    @Test void aDigitOfItsOwnOrAnUnknownFactIsRefused() {
        assertThat(AgentReadAnswerComposer.render("{\"paragraphs\":[\"FCR là 9.\"]}", facts())).isEmpty();
        assertThat(AgentReadAnswerComposer.render("{\"paragraphs\":[\"FCR là {{F99}}.\"]}", facts())).isEmpty();
        assertThat(AgentReadAnswerComposer.render("{\"paragraphs\":[\"ok\"],\"extra\":1}", facts())).isEmpty();
        assertThat(AgentReadAnswerComposer.render("not json", facts())).isEmpty();
    }
}
