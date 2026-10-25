package com.smartcattle.core_service.domain.operations.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetStatus;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Tests the SQL boundary, not a mocked OperationsRepository. No database is contacted. */
class OperationsPersistenceBoundaryTest {
    private final UUID farm = UUID.randomUUID(), id = UUID.randomUUID(), actor = UUID.randomUUID();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final OperationsRepository repository = new OperationsRepository(jdbc, new ObjectMapper());

    @Test void callersCannotChooseRawColumnsOrTheReadProjection() {
        assertThat(Arrays.stream(OperationsRepository.class.getMethods())
                .filter(method -> Arrays.stream(method.getParameterTypes()).anyMatch(type ->
                        Map.class.isAssignableFrom(type) || type == Class.class)).map(Method::getName))
                .as("persistence callers must use business fields, never columns or arbitrary row types")
                .isEmpty();
    }

    @Test void feedingCancellationPersistsEffectiveBusinessTimeAndFarmPredicate() throws Exception {
        var cancelledAt = LocalDateTime.of(2026, 10, 22, 14, 15);
        invoke("cancelFeedSchedule", new Class<?>[]{UUID.class, UUID.class, LocalDateTime.class}, farm, id, cancelledAt);
        Object[] args = mutation("update feeding_schedules set status=?,cancellation_effective_at=?,updated_at=? where farm_id=? and id=?");
        assertThat(args).hasSize(5);
        assertThat(args[0]).isEqualTo("CANCELLED");
        assertThat(args[1]).isEqualTo(cancelledAt);
        assertThat(args[2]).isInstanceOf(Timestamp.class);
        assertThat(Arrays.copyOfRange(args, 3, 5)).containsExactly(farm, id);
    }

    @Test void feedLogVoidKeepsReasonActorAndSystemTimestampWithoutChangingCostSnapshot() throws Exception {
        invoke("voidFeedLog", new Class<?>[]{UUID.class, UUID.class, UUID.class, String.class}, farm, id, actor, "Incorrect quantity");
        Object[] args = mutation("update daily_feed_logs set status=?,void_reason=?,voided_by=?,voided_at=? where farm_id=? and id=?");
        assertThat(Arrays.copyOfRange(args, 0, 3)).containsExactly("VOIDED", "Incorrect quantity", actor);
        assertThat(args[3]).isInstanceOf(Timestamp.class);
        assertThat(Arrays.copyOfRange(args, 4, 6)).containsExactly(farm, id);
    }

    @Test void derivedFeedStatusDoesNotOverwriteCancellationOrTimingFields() throws Exception {
        invoke("updateFeedScheduleStatus", new Class<?>[]{UUID.class, UUID.class, ScheduleStatus.class}, farm, id, ScheduleStatus.IN_PROGRESS);
        Object[] args = mutation("update feeding_schedules set status=?,updated_at=? where farm_id=? and id=?");
        assertThat(args[0]).isEqualTo("IN_PROGRESS");
        assertThat(Arrays.copyOfRange(args, 2, 4)).containsExactly(farm, id);
    }

    @Test void completingVaccinationTargetDoesNotClearHistoricalReasonOrSelection() throws Exception {
        invoke("completeVaccinationTarget", new Class<?>[]{UUID.class, UUID.class}, farm, id);
        Object[] args = mutation("update vaccination_targets set status=?,updated_at=? where farm_id=? and id=?");
        assertThat(args[0]).isEqualTo("COMPLETED");
        assertThat(Arrays.copyOfRange(args, 2, 4)).containsExactly(farm, id);
    }

    @Test void pendingVaccinationTargetExplicitlyClearsReason() throws Exception {
        invoke("updateVaccinationTargetStatus", new Class<?>[]{UUID.class, UUID.class, TargetStatus.class, String.class}, farm, id, TargetStatus.PENDING, null);
        Object[] args = mutation("update vaccination_targets set status=?,reason=?,updated_at=? where farm_id=? and id=?");
        assertThat(args[0]).isEqualTo("PENDING");
        assertThat(args[1]).isNull();
        assertThat(Arrays.copyOfRange(args, 3, 5)).containsExactly(farm, id);
    }

    @Test void reselectingVaccinationTargetRetainsExplicitSkipUntilSeparateStatusCommand() throws Exception {
        invoke("reselectVaccinationTarget", new Class<?>[]{UUID.class, UUID.class}, farm, id);
        Object[] args = mutation("update vaccination_targets set selected=?,updated_at=? where farm_id=? and id=?");
        assertThat(args[0]).isEqualTo(true);
        assertThat(Arrays.copyOfRange(args, 2, 4)).containsExactly(farm, id);
    }

    @Test void initialTimingSnapshotWritesNullableClearsWithoutBumpingTaskVersion() throws Exception {
        var starts = LocalDateTime.of(2026, 10, 22, 10, 0);
        invoke("initializeWorkTiming", new Class<?>[]{UUID.class, UUID.class, UUID.class, TimingState.class,
                LocalDateTime.class, LocalDateTime.class, Long.class, UUID.class},
                farm, id, null, TimingState.REPLAN_REQUIRED, starts, starts.plusHours(1), 3L, null);
        Object[] args = mutation("update work_tasks set time_slot_id=?,timing_state=?,planned_starts_at=?,planned_ends_at=?,time_plan_version=?,execution_round_id=? where farm_id=? and id=?");
        assertThat(args).containsExactly(null, "REPLAN_REQUIRED", starts, starts.plusHours(1), 3L, null, farm, id);
    }

    private void invoke(String name, Class<?>[] types, Object... args) throws Exception {
        Method method = Arrays.stream(OperationsRepository.class.getMethods())
                .filter(candidate -> candidate.getName().equals(name) && Arrays.equals(candidate.getParameterTypes(), types))
                .findFirst().orElse(null);
        assertThat(method).as("typed persistence operation %s must exist", name).isNotNull();
        try { method.invoke(repository, args); }
        catch (InvocationTargetException error) {
            if (error.getCause() instanceof RuntimeException cause) throw cause;
            throw error;
        }
    }

    private Object[] mutation(String sql) {
        var statement = ArgumentCaptor.forClass(String.class);
        var arguments = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(statement.capture(), arguments.capture());
        assertThat(statement.getValue()).isEqualTo(sql);
        return arguments.getValue();
    }
}
