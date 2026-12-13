package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** The READ answer lock: only the server's values reach the user, written in by the server. */
class AgentReadAnswerComposerTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Locale vi = Locale.forLanguageTag("vi");

    private java.util.List<AgentReadAnswerComposer.Fact> facts() {
        var data = JSON.readTree("""
                {"batchId":"5d974210-def9-4fdb-9d9c-1fc32b0a7798","batchName":"Lô FCR chuẩn",
                 "fcr":{"fcr":9.090909,"totalFeedKg":250,"totalGainKg":27.5,"reasons":[]},
                 "feeding":{"recordedFeedCost":3125000}}""");
        return AgentReadAnswerComposer.facts(data, vi, "fcr.summary");
    }

    @Test void pagedAnswersKeepTheMatchCountButNotPaginationInternals() {
        var data = JSON.readTree("""
                {"page":0,"size":20,"totalElements":35,"totalPages":2,"items":[{"size":7}]}
                """);
        var facts = AgentReadAnswerComposer.facts(data, Locale.ENGLISH, "work_task.list");
        assertThat(facts).extracting(AgentReadAnswerComposer.Fact::path)
                .containsExactly("matchingRecords", "items[0].size");
        assertThat(facts).extracting(AgentReadAnswerComposer.Fact::value).containsExactly("35", "7");
        var nested = JSON.readTree("""
                {"page":{"page":0,"size":20,"totalElements":0,"totalPages":0},"items":[]}
                """);
        assertThat(AgentReadAnswerComposer.facts(nested, vi, "work_task.list"))
                .containsExactly(new AgentReadAnswerComposer.Fact("F1", "matchingRecords", "0"));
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

    @Test void namedCurrentHeadcountAndItsFollowupUseOnlyTheMatchingServerCount() {
        var gateway = mock(AiGateway.class);
        var composer = new AgentReadAnswerComposer(gateway);
        var herd = JSON.readTree("""
                {"activeCattleCount":4,
                 "byBarn":[{"name":"Chuồng Xanh","cattleCount":3},{"name":"Chuồng Vàng","cattleCount":1}],
                 "byProductionBatch":[{"name":"Lô Sớm","cattleCount":1},{"name":"Lô Muộn","cattleCount":3}]}
                """);
        assertThat(composer.compose(null, "Đàn bò ở Lô Sớm hiện có mấy con?", "herd.report", herd, vi, null))
                .contains("Lô Sớm hiện có 1 con bò.");
        assertThat(composer.compose(null, "Lô Muộn thì sao?", "herd.report", herd, vi, null))
                .contains("Lô Muộn hiện có 3 con bò.");
        assertThat(composer.compose(null, "Thế còn chuồng Vàng?", "herd.report", herd, vi, null))
                .contains("Chuồng Vàng hiện có 1 con bò.");
        verifyNoInteractions(gateway);
    }

    @Test void namedHeadcountDoesNotTreatAnAbsentGroupAsZeroOrReuseASnapshotForPastDates() {
        var herd = JSON.readTree("""
                {"byBarnTruncated":true,"byBarn":[{"name":"Chuồng Trống","cattleCount":0}]}
                """);
        assertThat(AgentHerdCountAnswer.answer("Chuồng Trống hiện có bao nhiêu con?", herd, vi))
                .contains("Chuồng Trống hiện có 0 con bò.");
        assertThat(AgentHerdCountAnswer.answer("Còn Chuồng Vàng?", herd, vi)).isEmpty();
        assertThat(AgentHerdCountAnswer.answer("Chuồng Trống tháng trước có mấy con?", herd, vi)).isEmpty();
        assertThat(AgentHerdCountAnswer.answer("Chuồng Trống chứa tối đa mấy con?", herd, vi)).isEmpty();
    }

    @Test void namedCapacityUsesTheMatchingBarnCapacityNotOccupancy() {
        var gateway = mock(AiGateway.class);
        var barns = JSON.readTree("""
                {"items":[{"name":"Chuồng Xanh","capacity":10,"occupancy":3},
                          {"name":"Chuồng Vàng","capacity":14,"occupancy":1}]}
                """);
        var composer = new AgentReadAnswerComposer(gateway);
        String firstQuestion = "Chuồng Vàng chứa tối đa được mấy con?";
        assertThat(composer.compose(null, firstQuestion, "barn.list", barns, vi, null))
                .contains("Chuồng Vàng có sức chứa tối đa 14 con.");
        assertThat(composer.compose(null, "Còn chuồng Xanh thì sao?", "barn.list", barns, vi, firstQuestion))
                .contains("Chuồng Xanh có sức chứa tối đa 10 con.");
        assertThat(AgentBarnCapacityAnswer.answer("Còn chuồng Xanh thì sao?", null, barns.path("items"), vi))
                .isEmpty();
        assertThat(AgentBarnCapacityAnswer.answer("Chuồng Vàng có bao nhiêu con?", firstQuestion,
                barns.path("items"), vi)).isEmpty();
        verifyNoInteractions(gateway);
    }

    @Test void datesAndTimesAreLocalizedBeforeTheModelRendersThem() {
        var data = JSON.readTree("""
                {"startDate":"2026-11-24","scheduledTime":"08:00:00",
                 "startsAt":"2026-11-24T08:00:00","name":"2026-11-24",
                 "createdAt":"2026-11-24T01:00:00Z"}
                """);
        assertThat(AgentReadAnswerComposer.facts(data, vi, "care.schedule.list"))
                .extracting(AgentReadAnswerComposer.Fact::value)
                .containsExactly("24/11/2026", "08:00", "08:00 ngày 24/11/2026", "2026-11-24",
                        "01:00 ngày 24/11/2026 (UTC)");
    }

    @Test void checkOnlyGeneratedProseNotFarmTextForLanguageDrift() {
        var facts = AgentReadAnswerComposer.facts(JSON.readTree("""
                {"initialHealthStatus":"Bình thường","status":"ACTIVE"}
                """), Locale.ENGLISH, "cattle.get");
        assertThat(AgentReadAnswerComposer.render("""
                {"paragraphs":["Cân nặng lúc nhập chuồng của bò là {{F1}}."]}
                """, facts, Locale.ENGLISH)).isEmpty();
        assertThat(AgentReadAnswerComposer.render("""
                {"paragraphs":["The animal is {{F2}} on the farm."]}
                """, facts, Locale.ENGLISH)).isEmpty();
        assertThat(AgentReadAnswerComposer.render("""
                {"paragraphs":["Health on arrival: {{F1}}."]}
                """, facts, Locale.ENGLISH)).contains("Health on arrival: Bình thường.");
    }

    @Test void cattleFactsTranslateEnumsButKeepTheFarmersText() {
        var data = JSON.readTree("""
                {"code":"ACTIVE","status":"ACTIVE","sex":"MALE","breed":"Lai Sind"}
                """);
        assertThat(AgentReadAnswerComposer.facts(data, vi, "cattle.get"))
                .extracting(AgentReadAnswerComposer.Fact::value)
                .containsExactly("ACTIVE", "đang nuôi", "đực", "Lai Sind");
        assertThat(AgentReadAnswerComposer.facts(data, Locale.ENGLISH, "cattle.list"))
                .extracting(AgentReadAnswerComposer.Fact::value)
                .containsExactly("ACTIVE", "on the farm", "male", "Lai Sind");
        assertThat(data.path("status").asString()).isEqualTo("ACTIVE");
    }

    @Test void statusLabelsFollowTheToolAndLocaleWithoutRenamingBusinessData() {
        var data = JSON.readTree("""
                {"items":[{"name":"ACTIVE","status":"ACTIVE","startDate":"2026-11-24"},
                          {"name":"Lô Cũ","status":"COMPLETED"}]}
                """);
        assertThat(AgentReadAnswerComposer.facts(data, vi, "production_batch.list"))
                .extracting(AgentReadAnswerComposer.Fact::value)
                .containsExactly("ACTIVE", "đang nuôi", "24/11/2026", "Lô Cũ", "đã kết thúc");
        assertThat(AgentReadAnswerComposer.facts(data, Locale.ENGLISH, "production_batch.list"))
                .extracting(AgentReadAnswerComposer.Fact::value)
                .containsExactly("ACTIVE", "active", "24 Nov 2026", "Lô Cũ", "completed");
        assertThat(data.at("/items/0/status").asString()).isEqualTo("ACTIVE");
        assertThat(data.at("/items/0/startDate").asString()).isEqualTo("2026-11-24");
    }
}
