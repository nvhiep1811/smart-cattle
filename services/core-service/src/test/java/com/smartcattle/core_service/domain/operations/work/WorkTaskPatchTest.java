package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkTaskPatchTest {
    private static final UUID ID=UUID.randomUUID(), FARM=UUID.randomUUID(), MEMBER=UUID.randomUUID();
    private static final UUID SLOT=UUID.randomUUID(), ROUND=UUID.randomUUID();
    private static final LocalDateTime AT=LocalDateTime.of(2026,10,22,8,0,0,123456000);

    private WorkTask task() {
        return new WorkTask(ID,FARM,null,null,null,AT,MEMBER,"IN_PROGRESS",MEMBER,Instant.EPOCH,Instant.EPOCH,
                SourceType.STANDALONE,"Title","Description",AT.plusHours(1),Priority.NORMAL,40,"Working","Result","Reason",
                AT.minusMinutes(1),AT,7L,SLOT,TimingState.RESERVED,AT,AT.plusHours(1),4L,ROUND,null,null,null);
    }

    @Test void absentIsNotExplicitNullAndNoopValuesDoNotBecomeWrites() {
        var before=task();var omitted=new WorkTaskPatch();
        assertThat(omitted.isEmpty()).isTrue();assertThat(omitted.differsFrom(before)).isFalse();
        assertThat(new WorkTaskPatch().description("Description").changesAgainst(before)).isEmpty();
        var cleared=new WorkTaskPatch().description(null);
        assertThat(cleared.isEmpty()).isFalse();
        assertThat(cleared.changesAgainst(before)).containsExactly(new WorkTaskPatch.Change(WorkTaskPatch.Field.DESCRIPTION,null));
        assertThat(FieldChange.<String>absent().orElse("original")).isEqualTo("original");
        assertThat(FieldChange.<String>set(null).orElse("original")).isNull();
    }

    @Test void mergeRetainsWriteOrderUsesLastValueIncludingNullAndDoesNotAliasSource() {
        var source=new WorkTaskPatch().description(null).status("COMPLETED");
        var merged=new WorkTaskPatch().status("PLANNED").progressNote(null).merge(source);
        source.description("later change");
        assertThat(merged.changesAgainst(task())).containsExactly(
                new WorkTaskPatch.Change(WorkTaskPatch.Field.STATUS,"COMPLETED"),
                new WorkTaskPatch.Change(WorkTaskPatch.Field.PROGRESS_NOTE,null),
                new WorkTaskPatch.Change(WorkTaskPatch.Field.DESCRIPTION,null));
        assertThat(merged.merge(merged).changesAgainst(task())).hasSize(3);
    }

    @Test void initialTimingFallbackPreservesUnspecifiedValuesButAllowsExplicitClearing() {
        var patch=new WorkTaskPatch();
        assertThat(patch.timeSlotIdOr(SLOT)).isEqualTo(SLOT);
        assertThat(patch.timingStateOr(TimingState.UNSCHEDULED)).isEqualTo(TimingState.UNSCHEDULED);
        assertThat(patch.plannedStartsAtOr(AT)).isEqualTo(AT);
        assertThat(patch.plannedEndsAtOr(AT.plusHours(1))).isEqualTo(AT.plusHours(1));
        assertThat(patch.timePlanVersionOr(4L)).isEqualTo(4L);
        assertThat(patch.executionRoundIdOr(ROUND)).isEqualTo(ROUND);
        patch.timeSlotId(null).timingState(TimingState.REPLAN_REQUIRED).plannedStartsAt(null).plannedEndsAt(null)
                .timePlanVersion(null).executionRoundId(null);
        assertThat(patch.timeSlotIdOr(SLOT)).isNull();
        assertThat(patch.timingStateOr(TimingState.RESERVED)).isEqualTo(TimingState.REPLAN_REQUIRED);
        assertThat(patch.plannedStartsAtOr(AT)).isNull();assertThat(patch.plannedEndsAtOr(AT)).isNull();
        assertThat(patch.timePlanVersionOr(4L)).isNull();assertThat(patch.executionRoundIdOr(ROUND)).isNull();
    }

    @Test void repositoryMapsEveryWritableFieldAndRetainsTenantVersionPredicatesAndNullValues() {
        var jdbc=mock(JdbcTemplate.class);var operations=mock(OperationsRepository.class);
        UUID replacement=UUID.randomUUID();var later=AT.plusDays(1);
        var patch=new WorkTaskPatch().title("New").description(null).scheduledAt(later).dueAt(later.plusHours(1))
                .priority(Priority.HIGH).assignedMembershipId(replacement).status("PLANNED").progressPercent(0)
                .progressNote(null).result(null).cancellationReason(null).startedAt(null).completedAt(null)
                .timeSlotId(null).timingState(TimingState.REPLAN_REQUIRED).plannedStartsAt(null).plannedEndsAt(null)
                .timePlanVersion(5L).executionRoundId(null);
        when(jdbc.update(anyString(),any(Object[].class))).thenAnswer(call->{
            assertThat(call.getArgument(0,String.class)).isEqualTo("update work_tasks set title=?,description=?,scheduled_at=?,due_at=?,priority=?,assigned_membership_id=?,status=?,progress_percent=?,progress_note=?,result=?,cancellation_reason=?,started_at=?,completed_at=?,time_slot_id=?,timing_state=?,planned_starts_at=?,planned_ends_at=?,time_plan_version=?,execution_round_id=?,updated_at=?,version=version+1 where farm_id=? and id=? and version=?");
            var arguments=Arrays.asList(call.getArguments()).subList(1,call.getArguments().length);
            assertThat(arguments.subList(0,19)).containsExactly("New",null,later,later.plusHours(1),"HIGH",replacement,"PLANNED",0,
                    null,null,null,null,null,null,"REPLAN_REQUIRED",null,null,5L,null);
            assertThat(arguments.get(19)).isInstanceOf(Timestamp.class);
            assertThat(arguments.subList(20,23)).containsExactly(FARM,ID,7L);
            return 1;
        });
        when(operations.getWorkTask(FARM,ID)).thenReturn(task());
        assertThat(new WorkTaskRepository(operations,jdbc).update(FARM,task(),patch)).isEqualTo(task());
        verify(jdbc).update(anyString(),any(Object[].class));
    }

    @Test void noopsAndWrongTenantDoNotReachSqlAndOptimisticConflictsRemainErrors() {
        var jdbc=mock(JdbcTemplate.class);var repo=new WorkTaskRepository(mock(OperationsRepository.class),jdbc);
        assertThatThrownBy(()->repo.update(FARM,task(),new WorkTaskPatch().status("IN_PROGRESS")))
                .hasMessageContaining("No work task changes");
        assertThatThrownBy(()->repo.update(UUID.randomUUID(),task(),new WorkTaskPatch().title("New")))
                .hasMessageContaining("Task outside current farm");
        verify(jdbc,never()).update(anyString(),any(Object[].class));
        assertThatThrownBy(()->repo.update(FARM,task(),new WorkTaskPatch().title("New")))
                .hasMessageContaining("Work task version conflict");
    }

    @Test void sharedFeedingProjectionMapsLocalTimestampAndKeepsBoundedTenantHistoryQuery() throws Exception {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{
            String sql=call.getArgument(0,String.class);
            assertThat(sql).contains("s.farm_id=?","s.state='RESERVED'","s.round_id is not null",
                    "p.feeding_schedule_id=?","h.farm_id=p.farm_id","h.first_date<=s.occurrence_at::date",
                    "h.last_date>=s.occurrence_at::date","order by s.occurrence_at,s.id limit 10001");
            assertThat(Arrays.asList(call.getArguments()).subList(2,4)).containsExactly(FARM,ID);
            var row=mock(ResultSet.class);
            when(row.getObject("id",UUID.class)).thenReturn(SLOT);
            when(row.getObject("round_id",UUID.class)).thenReturn(ROUND);
            when(row.getTimestamp("occurrence_at")).thenReturn(Timestamp.valueOf(AT));
            RowMapper<SharedFeedingSlot> mapper=call.getArgument(1);
            return List.of(mapper.mapRow(row,0));
        });
        assertThat(new WorkTimeRepository(jdbc).sharedFeedingSlots(FARM,ID))
                .containsExactly(new SharedFeedingSlot(SLOT,ROUND,AT));
    }
}
