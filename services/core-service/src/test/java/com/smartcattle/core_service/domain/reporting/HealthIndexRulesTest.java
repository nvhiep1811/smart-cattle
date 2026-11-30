package com.smartcattle.core_service.domain.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.Cases;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.DailyGain;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.FactorKind;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.HealthIndex;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.SkinScan;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.Temperature;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.Vaccination;
import com.smartcattle.core_service.domain.reporting.service.HealthIndexRules;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** The health index: five factor groups worth 100 points, scored only over the groups with data. */
class HealthIndexRulesTest {
    static final LocalDateTime AT = LocalDateTime.parse("2026-09-29T07:30:00");

    static Temperature temp(String c) { return new Temperature(new BigDecimal(c), AT); }
    static DailyGain gain(String kg) { return new DailyGain(new BigDecimal(kg), new BigDecimal("20"), 20); }
    static Cases noCases() { return new Cases(null, null, null); }
    static Cases cases(Severity s) { return new Cases(s, "Sốt", AT); }
    static Vaccination onTime() { return new Vaccination(0, "LMLM mũi 2", LocalDate.parse("2026-10-08"), null, null); }
    static Vaccination overdue() { return new Vaccination(1, null, null, null, null); }
    static SkinScan skin(String label) {
        return new SkinScan(label, label.equals("LSD") ? "Viêm da nổi cục" : "Khoẻ", new BigDecimal("81"), Instant.parse("2026-09-28T01:00:00Z"),
                java.util.UUID.fromString("00000000-0000-0000-0000-0000000000a1"), "DIAGNOSIS", null);
    }

    static int points(HealthIndex index, FactorKind kind) {
        return index.factors().stream().filter(f -> f.kind() == kind).findFirst().map(factor -> factor.points()).orElseThrow();
    }

    @Test
    void aHealthyAnimalWithEveryGroupScoresAHundred() {
        var index = HealthIndexRules.index(temp("38.5"), gain("0.84"), noCases(), onTime(), skin("HEALTHY"));
        assertThat(index.score()).isEqualTo(100);
        assertThat(index.factors()).extracting(factor -> factor.kind()).containsExactly(FactorKind.TEMPERATURE,
                FactorKind.DAILY_GAIN, FactorKind.HEALTH_CASES, FactorKind.VACCINATION, FactorKind.SKIN_SCAN);
        assertThat(index.factors()).extracting(factor -> factor.maxPoints()).containsExactly(25, 25, 20, 15, 15);
    }

    @Test
    void theDesignsRiskAnimalScoresFortyOne() {
        var index = HealthIndexRules.index(temp("40.0"), gain("0.46"), cases(Severity.MODERATE), onTime(), skin("LSD"));
        assertThat(points(index, FactorKind.TEMPERATURE)).isEqualTo(5);
        assertThat(points(index, FactorKind.DAILY_GAIN)).isEqualTo(10);
        assertThat(points(index, FactorKind.HEALTH_CASES)).isEqualTo(8);
        assertThat(points(index, FactorKind.VACCINATION)).isEqualTo(15);
        assertThat(points(index, FactorKind.SKIN_SCAN)).isEqualTo(3);
        assertThat(index.score()).isEqualTo(41);
    }

    @Test
    void bandsFollowTheThresholds() {
        assertThat(points(HealthIndexRules.index(temp("37.5"), null, noCases(), null, null), FactorKind.TEMPERATURE)).isEqualTo(15);
        assertThat(points(HealthIndexRules.index(temp("39.3"), null, noCases(), null, null), FactorKind.TEMPERATURE)).isEqualTo(25);
        assertThat(points(HealthIndexRules.index(temp("39.4"), null, noCases(), null, null), FactorKind.TEMPERATURE)).isEqualTo(25);
        assertThat(points(HealthIndexRules.index(temp("39.5"), null, noCases(), null, null), FactorKind.TEMPERATURE)).isEqualTo(15);
        assertThat(points(HealthIndexRules.index(temp("39.9"), null, noCases(), null, null), FactorKind.TEMPERATURE)).isEqualTo(15);
        assertThat(points(HealthIndexRules.index(temp("40.0"), null, noCases(), null, null), FactorKind.TEMPERATURE)).isEqualTo(5);
        assertThat(points(HealthIndexRules.index(null, gain("0.78"), noCases(), null, null), FactorKind.DAILY_GAIN)).isEqualTo(18);
        assertThat(points(HealthIndexRules.index(null, gain("0.10"), noCases(), null, null), FactorKind.DAILY_GAIN)).isEqualTo(5);
        assertThat(points(HealthIndexRules.index(null, gain("-0.20"), noCases(), null, null), FactorKind.DAILY_GAIN)).isEqualTo(0);
        assertThat(points(HealthIndexRules.index(null, null, cases(Severity.MILD), null, null), FactorKind.HEALTH_CASES)).isEqualTo(15);
        assertThat(points(HealthIndexRules.index(null, null, cases(Severity.SEVERE), null, null), FactorKind.HEALTH_CASES)).isEqualTo(0);
        assertThat(points(HealthIndexRules.index(null, null, noCases(), overdue(), null), FactorKind.VACCINATION)).isEqualTo(0);
    }

    @Test
    void groupsWithoutDataAreLeftOutOfTheScore() {
        var onlyCases = HealthIndexRules.index(null, null, noCases(), null, null);
        assertThat(onlyCases.score()).isEqualTo(100);
        assertThat(onlyCases.factors()).filteredOn(f -> f.points() == null).hasSize(4);
        // (15 + 20) / (25 + 20)
        assertThat(HealthIndexRules.index(temp("39.5"), null, noCases(), null, null).score()).isEqualTo(78);
    }
}
