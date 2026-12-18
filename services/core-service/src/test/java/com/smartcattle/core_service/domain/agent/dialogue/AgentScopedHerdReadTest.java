package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.reporting.api.ScopedHerdCounts;
import com.smartcattle.core_service.domain.reporting.api.ScopedHerdCounts.Group;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentScopedHerdReadTest {
    private static final Locale VI = Locale.forLanguageTag("vi");
    private static final String QUESTION =
            "Lô Brahman · 09/12 đang nuôi bao nhiêu con? Chỉ trả lời cho lô đó, đừng cộng cả trại.";
    private final UUID farm = UUID.randomUUID();
    private final ScopedHerdCounts counts = mock(ScopedHerdCounts.class);
    private final AgentScopedHerdRead reader = new AgentScopedHerdRead(counts);
    private final Group lot = new Group(false, UUID.randomUUID(), "Lô Brahman · 09/12", 1);
    private final Group barn = new Group(true, UUID.randomUUID(), "Vỗ béo B2", 0);

    @Test void answersOnlyTheNamedLotEvenWhenABarnSharesItsLabel() {
        when(counts.matching(farm, "brahman 09 12")).thenReturn(List.of(
                new Group(true, UUID.randomUUID(), "Brahman · 09/12", 99), lot));
        AgentTurn turn = reader.resolve(farm, QUESTION, List.of(), VI).orElseThrow();
        assertThat(turn.kind()).isEqualTo(ReplyKind.READ);
        assertThat(turn.toolName()).isEqualTo("herd.report");
        assertThat(turn.data()).isEqualTo(Map.of("byBarn", List.of(), "byProductionBatch", List.of(Map.of(
                "id", lot.id(), "name", lot.name(), "cattleCount", 1L, "unassigned", false))));
        assertThat(turn.reply()).contains(lot.name(), "1 con").doesNotContain("99");
        assertThat(turn.presentationVersion()).isEqualTo(AgentReadPresentation.COMPOSED_VERSION);
    }

    @Test void asksAboutTheActualBarnWithoutReportingItsCountForAMisnamedLot() {
        when(counts.matching(farm, "vo beo")).thenReturn(List.of(barn));
        AgentTurn turn = reader.resolve(farm, "Lô Vỗ béo có mấy con bò?", List.of(), VI).orElseThrow();
        assertThat(turn.kind()).isEqualTo(ReplyKind.CLARIFICATION);
        assertThat(turn.data()).isNull();
        assertThat(turn.reply()).contains("chuồng", "Vỗ béo B2").doesNotContain("0 con");
    }

    @Test void aVerifiedEmptyBarnIsZeroIncludingOnFollowUp() {
        when(counts.matching(farm, "vo beo b2")).thenReturn(List.of(barn));
        var turn = reader.resolve(farm, "Thế còn chuồng Vỗ béo B2?", List.of(QUESTION), VI).orElseThrow();
        assertThat(turn.reply()).contains("Vỗ béo B2", "0 con");
        assertThat(turn.data()).isEqualTo(Map.of("byProductionBatch", List.of(), "byBarn", List.of(Map.of(
                "id", barn.id(), "name", barn.name(), "cattleCount", 0L, "unassigned", false))));
    }

    @Test void englishQuestionsAndEllipticalFollowUpsRetainTheRequestedDimension() {
        when(counts.matching(farm, "brahman 09 12")).thenReturn(List.of(lot));
        String question = "How many cattle are in batch Brahman 09/12?";
        var answer = reader.resolve(farm, question, List.of(), Locale.ENGLISH).orElseThrow();
        assertThat(answer.reply()).contains(lot.name(), "1 head");
        when(counts.matching(farm, "vo beo b2")).thenReturn(List.of(barn));
        assertThat(reader.resolve(farm, "What about barn Vo beo B2?", List.of(question), Locale.ENGLISH)
                .orElseThrow().reply()).contains(barn.name(), "0 head");
    }

    @Test void ambiguousOrUnknownNamesNeverFallThroughToTheFarmReport() {
        when(counts.matching(farm, "brahman")).thenReturn(List.of(
                lot, new Group(false, UUID.randomUUID(), "Brahman 10/12", 7)));
        for (String prompt : List.of("Lô Brahman có mấy con?", "Lô XYZ có bao nhiêu con?",
                "How many cattle are in barn Z99?", "Lô A và lô B có mấy con?")) {
            AgentTurn turn = reader.resolve(farm, prompt, List.of(), VI).orElseThrow();
            assertThat(turn.kind()).isEqualTo(ReplyKind.CLARIFICATION);
            assertThat(turn.data()).isNull();
        }
    }

    @Test void namesThatContainQueryWordsCannotResolveToAShorterNeighbour() {
        var grass = new Group(false, UUID.randomUUID(), "Lô Cỏ Xanh", 3);
        var longName = new Group(true, UUID.randomUUID(), "A Hiền", 4);
        var shortName = new Group(true, UUID.randomUUID(), "A", 9);
        when(counts.matching(farm, "co xanh")).thenReturn(List.of(grass));
        when(counts.matching(farm, "a hien")).thenReturn(List.of(longName));
        when(counts.matching(farm, "a")).thenReturn(List.of(shortName, longName));
        assertThat(reader.resolve(farm, "Lô Cỏ Xanh có mấy con?", List.of(), VI)
                .orElseThrow().reply()).contains("Cỏ Xanh", "3 con");
        assertThat(reader.resolve(farm, "How many cows are in barn A Hien?", List.of(), Locale.ENGLISH)
                .orElseThrow().reply()).contains("A Hiền", "4 head");
        assertThat(reader.resolve(farm, "Chuồng A Hiền có mấy con?", List.of(), VI)
                .orElseThrow().kind()).isEqualTo(ReplyKind.CLARIFICATION);
        when(counts.matching(farm, "a")).thenReturn(List.of(longName));
        assertThat(reader.resolve(farm, "Chuồng A Hiền có mấy con?", List.of(), VI)
                .orElseThrow().reply()).contains("A Hiền", "4 con");
    }

    @Test void aNonLatinNameCannotCollapseToAnotherLot() {
        var ascii = new Group(false, UUID.randomUUID(), "A", 9);
        var mixed = new Group(false, UUID.randomUUID(), "北 A", 2);
        var east = new Group(false, UUID.randomUUID(), "東", 3);
        when(counts.matching(farm, "a")).thenReturn(List.of(ascii));
        when(counts.matching(farm, "北 a")).thenReturn(List.of(mixed));
        when(counts.matching(farm, "東")).thenReturn(List.of(east));
        assertThat(reader.resolve(farm, "Lô 北 A có mấy con?", List.of(), VI)
                .orElseThrow().reply()).contains("北 A", "2 con");
        assertThat(reader.resolve(farm, "How many cattle in lot 東?", List.of(), Locale.ENGLISH)
                .orElseThrow().reply()).contains("東", "3 head");
    }

    @Test void aReferenceToTheSameLotCannotHideAnotherTarget() {
        when(counts.matching(farm, "brahman 09 12")).thenReturn(List.of(lot));
        for (String suffix : List.of("Và chuồng đó?", "Chỉ lô đó và lô Angus.",
                "Và lô Đỏ đang nuôi bao nhiêu con?", "And barn Do?")) {
            var turn = reader.resolve(farm, "Lô Brahman 09/12 có bao nhiêu con? " + suffix,
                    List.of(), VI).orElseThrow();
            assertThat(turn.kind()).as(suffix).isEqualTo(ReplyKind.CLARIFICATION);
            assertThat(turn.data()).isNull();
        }
    }

    @Test void aBareFollowUpCannotAssumeHeadcountFromACapacityQuestion() {
        when(counts.matching(farm, "vo beo b2")).thenReturn(List.of(barn));
        var turn = reader.resolve(farm, "Còn chuồng Vỗ béo B2?",
                List.of("Sức chứa chuồng A là bao nhiêu con?"), VI).orElseThrow();
        assertThat(turn.kind()).isEqualTo(ReplyKind.CLARIFICATION);
    }

    @Test void aChangeOfTopicEndsTheCountEvenWhenTheNewQuestionMentionsABarn() {
        when(counts.matching(farm, "vo beo b2")).thenReturn(List.of(barn));
        for (String other : List.of("Ai phụ trách chuồng A?", "When was barn A cleaned?")) {
            var turn = reader.resolve(farm, "What about barn Vo beo B2?", List.of(QUESTION, other),
                    Locale.ENGLISH).orElseThrow();
            assertThat(turn.kind()).isEqualTo(ReplyKind.CLARIFICATION);
            assertThat(turn.data()).isNull();
        }
        var continued = reader.resolve(farm, "Vậy chuồng Vỗ béo B2 thì sao?",
                List.of(QUESTION, "What about barn A?"), VI).orElseThrow();
        assertThat(continued.kind()).isEqualTo(ReplyKind.READ);
    }

    @Test void unscopedReadsStillUseTheRegularReport() {
        for (String prompt : List.of("Cả trại có bao nhiêu con?", "Thống kê đàn bò theo từng lô",
                "Break down the herd by barn", "How many cattle are active?",
                "Which barn has the most cattle?", "Lô nào có nhiều bò nhất?")) {
            assertThat(reader.resolve(farm, prompt, List.of(), VI)).isEmpty();
        }
    }
}
