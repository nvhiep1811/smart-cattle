package com.smartcattle.core_service.domain.reporting.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.FeedLogItem;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.Meal;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.Source;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LotFeedLogPunctualityTest {
    private static final LocalDateTime MEAL = LocalDateTime.of(2026, 11, 30, 16, 0);

    /** A task feeding fed {@code late} minutes from its 16:00 meal, received {@code received} minutes after. */
    private static FeedLogItem fed(Integer late, int received, boolean inWindow, String status, boolean task) {
        LocalDateTime fedAt = MEAL.plusMinutes(late == null ? 0 : late);
        return new FeedLogItem(UUID.randomUUID(), fedAt, MEAL, Meal.AFTERNOON, UUID.randomUUID(), "Cám", BigDecimal.ONE,
                "bao", BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, task ? UUID.randomUUID() : null, "Bảo", "An", false,
                null, 0, task ? Source.TASK : Source.MANUAL, status, null, null, null, inWindow,
                late == null ? null : MEAL, late, fedAt.plusMinutes(received));
    }

    @Test
    void countsMealsOnTimeLateEarlyAndSentLaterOverTheFcrPeriodsTaskFeedingsOnly() {
        var p = LotFeedLogService.punctuality(List.of(
                fed(10, 1, true, "ACTIVE", true),      // on time
                fed(-30, 1, true, "ACTIVE", true),     // on time at the edge
                fed(510, 1, true, "ACTIVE", true),     // late 8 h 30
                fed(-45, 240, true, "ACTIVE", true),   // early, and waited 4 h for signal
                fed(null, 30, true, "ACTIVE", true),   // no meal: not a meal, but sent later
                fed(600, 1, false, "ACTIVE", true),    // outside the FCR period
                fed(600, 1, true, "VOIDED", true),     // cancelled
                fed(600, 1, true, "ACTIVE", false)));  // manual
        assertThat(p.onTimeMinutes()).isEqualTo(30);
        assertThat(p.meals()).isEqualTo(4);
        assertThat(p.onTime()).isEqualTo(2);
        assertThat(p.late()).isEqualTo(1);
        assertThat(p.early()).isEqualTo(1);
        assertThat(p.sentLater()).isEqualTo(2);
    }
}
