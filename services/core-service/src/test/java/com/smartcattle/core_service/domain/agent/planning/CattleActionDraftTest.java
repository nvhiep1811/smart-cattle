package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.dialogue.AgentDraftSourcePolicy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CattleActionDraftTest {
    private static final String CATTLE = "00000000-0000-0000-0000-000000000001";
    private static final String BARN = "00000000-0000-0000-0000-000000000002";
    private final GeminiActionDraftDecoder decoder = new GeminiActionDraftDecoder();
    private final AgentDraftSourcePolicy source = new AgentDraftSourcePolicy(new OperationsClock(
            Clock.fixed(Instant.parse("2026-10-17T00:00:00Z"), ZoneOffset.UTC)));

    @Test
    void modelReceivesTwoNarrowProposalDeclarationsWithoutExecutionFunctions() {
        var request = AgentModelPrompts.draft("Ghi cân bò đã quan sát");
        assertThat(request.functions()).extracting(f -> f.name()).contains("propose_growth_record", "propose_cattle_movement")
                .noneMatch(name -> name.contains("execute") || name.contains("approve"));
    }

    @Test
    void exactWeightDraftMustBeGroundedInExplicitCattleTimeAndMeasuredWeight() throws Exception {
        String args = """
                {"cattleId":"%s","measuredAt":"2026-02-01T08:30:00","weightKg":234.567}
                """.formatted(CATTLE);
        var choice = (AgentActionDraftChoice.ProposeTyped) decoder.decodeFunction("propose_growth_record", args);
        assertThat(choice.toolName()).isEqualTo("growth_record.create");
        String prompt = "Ghi cân bò " + CATTLE + " ngày 2026-02-01 08:30, cân nặng 234.567 kg.";
        assertThatCode(() -> source.validateTyped(prompt, choice)).doesNotThrowAnyException();
        for (String invalid : new String[]{prompt.replace("234.567", "234.568"), prompt.replace("2026-02-01 08:30", "hôm qua"),
                prompt.replace(CATTLE, BARN), prompt + " và xóa bò đó"}) {
            assertThatThrownBy(() -> source.validateTyped(invalid, choice)).isInstanceOf(AppException.class);
        }
        var forged = new ObjectMapper().readTree(args);
        ((ObjectNode) forged).put("note", "Invented note");
        assertThatThrownBy(() -> source.validateTyped(prompt, new AgentActionDraftChoice.ProposeTyped("growth_record.create", forged)))
                .isInstanceOf(AppException.class);
    }

    @Test
    void movementDraftRequiresAnExplicitDestinationAndReasonNotAnInferredRelocation() {
        String args = """
                {"cattleId":"%s","toBarnId":"%s","movedAt":"2026-02-01T09:30:00","reason":"Vệ sinh chuồng"}
                """.formatted(CATTLE, BARN);
        var choice = (AgentActionDraftChoice.ProposeTyped) decoder.decodeFunction("propose_cattle_movement", args);
        assertThat(choice.toolName()).isEqualTo("cattle_movement.create");
        String prompt = "Chuyển bò " + CATTLE + " sang chuồng " + BARN + " ngày 2026-02-01 09:30, lý do Vệ sinh chuồng.";
        assertThatCode(() -> source.validateTyped(prompt, choice)).doesNotThrowAnyException();
        for (String invalid : new String[]{prompt.replace(BARN, CATTLE), prompt.replace("Vệ sinh chuồng", "không ghi lý do"),
                prompt + " rồi bán bò đó"}) {
            assertThatThrownBy(() -> source.validateTyped(invalid, choice)).isInstanceOf(AppException.class);
        }
        // Natural wording without the word "bò" must still count as a movement request.
        for (String natural : new String[]{
                "Chuyển " + CATTLE + " sang chuồng " + BARN + " ngày 2026-02-01 09:30, lý do Vệ sinh chuồng.",
                "Đưa " + CATTLE + " sang chuồng " + BARN + " ngày 2026-02-01 09:30, lý do Vệ sinh chuồng."}) {
            assertThatCode(() -> source.validateTyped(natural, choice)).doesNotThrowAnyException();
        }
        assertThatCode(() -> source.validateTyped("Dời con " + CATTLE + " qua chuồng " + BARN
                + " ngày 2026-02-01 09:30, lý do Vệ sinh chuồng.", choice)).doesNotThrowAnyException();
    }

    @Test
    void everydayWeightWordingIsAcceptedButOnlyWhenTheNumberIsGrounded() {
        String args = "{\"cattleId\":\"" + CATTLE + "\",\"measuredAt\":\"2026-02-01T08:30:00\",\"weightKg\":245}";
        var choice = (AgentActionDraftChoice.ProposeTyped) decoder.decodeFunction("propose_growth_record", args);
        // "ký" is the everyday word for kilograms, and "cân con ..." is how people say they weighed an animal.
        assertThatCode(() -> source.validateTyped("Sáng 2026-02-01 08:30 cân con " + CATTLE + " được 245 ký, ghi vào giúp.", choice))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> source.validateTyped("Sáng 2026-02-01 08:30 cân con " + CATTLE + " được 250 ký, ghi vào giúp.", choice))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> source.validateTyped("Ký 245 hợp đồng ngày 2026-02-01 08:30 cho " + CATTLE, choice))
                .isInstanceOf(AppException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"negativeWeight", "droppedSeconds", "ambiguousDate"})
    void actualSourceCannotSilentlyDropSignsSecondsOrCompetingDates(String scenario) {
        String args = "{\"cattleId\":\"" + CATTLE + "\",\"measuredAt\":\"2026-02-01T08:30:00\",\"weightKg\":234.567}";
        var choice = (AgentActionDraftChoice.ProposeTyped) decoder.decodeFunction("propose_growth_record", args);
        String prompt = "Ghi cân bò " + CATTLE + " ngày 2026-02-01 08:30, cân nặng 234.567 kg.";
        String invalid = switch (scenario) {
            case "negativeWeight" -> prompt.replace("234.567", "-234.567");
            case "droppedSeconds" -> prompt.replace("08:30", "08:30:59");
            case "ambiguousDate" -> prompt + " Hoặc ngày 2026-02-02.";
            default -> throw new IllegalArgumentException(scenario);
        };
        assertThatThrownBy(() -> source.validateTyped(invalid, choice)).isInstanceOf(AppException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"2026-02-01T08:30:59", "01/02/2026 lúc 08:30:59"})
    void exactObservedSecondsRemainUsableInsteadOfBeingRounded(String textTime) {
        String args = "{\"cattleId\":\"" + CATTLE + "\",\"measuredAt\":\"2026-02-01T08:30:59\",\"weightKg\":234.567}";
        var choice = (AgentActionDraftChoice.ProposeTyped) decoder.decodeFunction("propose_growth_record", args);
        assertThatCode(() -> source.validateTyped("Ghi cân bò " + CATTLE + " ngày " + textTime + " cân nặng 234.567 kg", choice))
                .doesNotThrowAnyException();
    }
}
