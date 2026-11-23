package com.smartcattle.core_service.domain.operations.healthcase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.smartcattle.core_service.common.exception.AppException;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Chấm điểm khi báo (design: luồng làm việc, mục 10, lớp 1). Points: ủ rũ 1, ăn giảm 1, bỏ ăn 2, ho 1, thở gấp 2,
 * tiêu chảy 1, què 1, chướng bụng 2, 39.5–39.9 °C 1. Pull out now: a contagious sign, lying down, 40 °C or more, or 3
 * points; watch: 2 points or 39.5–39.9 °C; note: the rest.
 */
class HealthSignsTest {

    @Test
    void aContagiousSignPullsTheCowOutAtOnce() {
        var t = HealthSigns.triage(List.of("SKIN_NODULES"), null);
        assertThat(t.level()).isEqualTo("PULL");
        assertThat(t.contagious()).isTrue();
        assertThat(t.severity()).isEqualTo("SEVERE");
    }

    @Test
    void pointsAndTemperatureDecideTheRest() {
        assertThat(HealthSigns.triage(List.of("COUGH"), null).level()).isEqualTo("NOTE");
        assertThat(HealthSigns.triage(List.of("COUGH", "EAT_LESS"), null).level()).isEqualTo("WATCH");
        assertThat(HealthSigns.triage(List.of("COUGH"), new BigDecimal("39.6")).level()).isEqualTo("WATCH");
        assertThat(HealthSigns.triage(List.of(), new BigDecimal("39.7")).level()).isEqualTo("WATCH");
        assertThat(HealthSigns.triage(List.of("NOT_EATING", "COUGH"), null).level()).isEqualTo("PULL");
        assertThat(HealthSigns.triage(List.of("COUGH"), new BigDecimal("40.0")).level()).isEqualTo("PULL");
        assertThat(HealthSigns.triage(List.of("DOWN"), null).level()).isEqualTo("PULL");
        var watch = HealthSigns.triage(List.of("DIARRHEA", "DULL"), null);
        assertThat(watch.contagious()).isFalse();
        assertThat(watch.severity()).isEqualTo("MODERATE");
        assertThat(HealthSigns.triage(List.of("LAME"), null).severity()).isEqualTo("MILD");
    }

    @Test
    void unknownSignsAreRefused() {
        assertThatThrownBy(() -> HealthSigns.triage(List.of("SNEEZE"), null)).isInstanceOf(AppException.class);
    }
}
