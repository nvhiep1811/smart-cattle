package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.Cases;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.DailyGain;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.FactorKind;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.HealthFactor;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.HealthIndex;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.HealthIndexAssessment;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.SkinScan;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.Temperature;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.Vaccination;
import java.math.BigDecimal;
import java.util.List;

/**
 * Scores the health index of one animal. Thresholds follow the design (SmartCattle Cổng trang trại · Chi tiết
 * chuồng) and are placeholders until a veterinarian confirms them.
 */
public final class HealthIndexRules {
    private HealthIndexRules() { }

    public static final int TEMPERATURE_DAYS = 14;
    /** Same window as the barn overview's attention list. */
    public static final int CASE_DAYS = 14;
    public static final int GAIN_DAYS = 30;
    public static final int SKIN_SCAN_DAYS = 30;
    /** Target daily gain in kg; the UI marks it on the gain bar. */
    public static final BigDecimal TARGET_DAILY_GAIN = new BigDecimal("0.80");

    private static final BigDecimal HIGH_FEVER = new BigDecimal("40.0");
    private static final BigDecimal FEVER = new BigDecimal("39.5");
    private static final BigDecimal COLD = new BigDecimal("38.0");

    public static HealthIndex index(Temperature temperature, DailyGain gain, Cases cases, Vaccination vaccination, SkinScan skin) {
        List<HealthFactor> factors = List.of(
                new HealthFactor(FactorKind.TEMPERATURE, temperature == null ? null : temperature(temperature.celsius()), 25),
                new HealthFactor(FactorKind.DAILY_GAIN, gain == null ? null : gain(gain.kgPerDay()), 25),
                new HealthFactor(FactorKind.HEALTH_CASES, cases == null ? null : cases(cases), 20),
                new HealthFactor(FactorKind.VACCINATION, vaccination == null ? null : vaccination.overdue() > 0 ? 0 : 15, 15),
                new HealthFactor(FactorKind.SKIN_SCAN, skin == null ? null : "HEALTHY".equals(skin.label()) ? 15 : 3, 15));
        int points = 0, max = 0;
        for (HealthFactor f : factors) {
            if (f.points() == null) continue;
            points += f.points();
            max += f.maxPoints();
        }
        Integer score = max == 0 ? null : Math.round(100f * points / max);
        int recorded = (temperature != null ? 1 : 0) + (gain != null ? 1 : 0)
                + (cases != null && cases.observedAt() != null ? 1 : 0)
                + (vaccination != null && (vaccination.overdue() > 0 || vaccination.nextDate() != null
                        || vaccination.lastVaccinatedAt() != null) ? 1 : 0)
                + (skin != null ? 1 : 0);
        int scored = (int) factors.stream().filter(f -> f.points() != null).count();
        return new HealthIndex(score, factors, temperature, gain, cases, vaccination, skin,
                new HealthIndexAssessment(true, "experimental-v1", recorded, scored, factors.size(),
                        "EXPERIMENTAL_HEALTH_INDEX_NOT_CLINICAL"));
    }

    /** Normal 38.0–39.4 °C (25); fever 39.5–39.9 °C or low below 38.0 °C (15); high fever from 40.0 °C (5). */
    private static int temperature(BigDecimal c) {
        if (c.compareTo(HIGH_FEVER) >= 0) return 5;
        if (c.compareTo(FEVER) >= 0 || c.compareTo(COLD) < 0) return 15;
        return 25;
    }

    /** Full marks from the 0.80 kg/day target, then 0.60, 0.40 and any gain; losing weight scores nothing. */
    private static int gain(BigDecimal kg) {
        if (kg.compareTo(TARGET_DAILY_GAIN) >= 0) return 25;
        if (kg.compareTo(new BigDecimal("0.60")) >= 0) return 18;
        if (kg.compareTo(new BigDecimal("0.40")) >= 0) return 10;
        return kg.signum() >= 0 ? 5 : 0;
    }

    private static int cases(Cases c) {
        if (c.worst() == null) return 20;
        return switch (c.worst()) {
            case MILD -> 15;
            case MODERATE -> 8;
            case SEVERE -> 0;
        };
    }
}
