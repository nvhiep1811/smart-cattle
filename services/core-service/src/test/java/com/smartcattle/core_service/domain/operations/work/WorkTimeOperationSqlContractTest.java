package com.smartcattle.core_service.domain.operations.work;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkTimeOperationSqlContractTest {
    private final UUID farm = UUID.randomUUID(), source = UUID.randomUUID();
    private final LocalDate day = LocalDate.of(2090, 1, 2);

    @Test void feedingCompletionUsesCancelledOrActiveLogAtExactOccurrence() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var at = day.atTime(10, 0);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenAnswer(call -> {
            assertThat(call.getArguments()).containsExactly("""
                    select exists(select 1 from feeding_schedules s where s.farm_id=? and s.id=? and
                        (s.status='CANCELLED' or exists(select 1 from daily_feed_logs l where l.farm_id=s.farm_id
                          and l.schedule_id=s.id and l.occurrence_at=? and l.status='ACTIVE')))
                    """, Boolean.class, farm, source, at);
            return true;
        });
        var repo = new WorkTimeRepository(jdbc);
        assertThat(repo.getClass().getMethod("feedingOccurrenceCompleted", UUID.class, UUID.class, LocalDateTime.class)
                .invoke(repo, farm, source, at)).isEqualTo(true);
    }

    @Test void roundReleaseKeepsEffectiveDatePredicateAndReturnsSlotIdentities() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var slot = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), eq(UUID.class), any(Object[].class))).thenAnswer(call -> {
            assertThat(call.getArguments()).containsExactly("update work_time_slots set state='RELEASED',released_at=now() where farm_id=? and round_id=? and state='RESERVED' and occurrence_at::date>=? returning id", UUID.class, farm, source, day);
            return List.of(slot);
        });
        var repo = new WorkTimeRepository(jdbc);
        assertThat(repo.getClass().getMethod("releaseRoundSlotsFrom", UUID.class, UUID.class, LocalDate.class)
                .invoke(repo, farm, source, day)).isEqualTo(List.of(slot));
    }
}
