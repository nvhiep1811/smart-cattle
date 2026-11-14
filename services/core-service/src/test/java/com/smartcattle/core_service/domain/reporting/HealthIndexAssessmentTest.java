package com.smartcattle.core_service.domain.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.Cases;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.Temperature;
import com.smartcattle.core_service.domain.reporting.service.HealthIndexRules;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HealthIndexAssessmentTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @Test void noCasesIsNotProofOfMeasuredHealthEvenWhenTheExperimentalScoreIsHundred() {
        JsonNode index = json.valueToTree(HealthIndexRules.index(null, null, new Cases(null, null, null), null, null));
        assertThat(index.path("score").asInt()).isEqualTo(100); // Preserve the approved experimental score.
        assertThat(index.path("assessment").path("experimental").asBoolean()).isTrue();
        assertThat(index.path("assessment").path("rulesVersion").asText()).isEqualTo("experimental-v1");
        assertThat(index.path("assessment").path("recordedFactorCount").asInt(-1)).isZero();
        assertThat(index.path("assessment").path("scoredFactorCount").asInt(-1)).isEqualTo(1);
        assertThat(index.path("assessment").path("noticeCode").asText())
                .isEqualTo("EXPERIMENTAL_HEALTH_INDEX_NOT_CLINICAL");
    }

    @Test void partialMeasurementsStayDistinguishableFromScoredGroups() {
        JsonNode index = json.valueToTree(HealthIndexRules.index(
                new Temperature(new BigDecimal("38.5"), LocalDateTime.parse("2026-11-13T08:00:00")),
                null, new Cases(null, null, null), null, null));
        assertThat(index.path("assessment").path("recordedFactorCount").asInt(-1)).isEqualTo(1);
        assertThat(index.path("assessment").path("scoredFactorCount").asInt(-1)).isEqualTo(2);
        assertThat(index.path("assessment").path("totalFactorCount").asInt(-1)).isEqualTo(5);
    }

    @Test void entirelyMissingInputsAreNotPresentedAsAnEvaluatedAnimal() {
        JsonNode index = json.valueToTree(HealthIndexRules.index(null, null, null, null, null));
        assertThat(index.path("score").isNull()).isTrue();
        assertThat(index.path("assessment").path("experimental").asBoolean()).isTrue();
        assertThat(index.path("assessment").path("recordedFactorCount").asInt(-1)).isZero();
        assertThat(index.path("assessment").path("scoredFactorCount").asInt(-1)).isZero();
    }
}
