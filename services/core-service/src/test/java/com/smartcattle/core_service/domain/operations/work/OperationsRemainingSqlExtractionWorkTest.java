package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.domain.notifications.repository.WorkNotificationRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OperationsRemainingSqlExtractionWorkTest {
    private final UUID farm=UUID.randomUUID(),source=UUID.randomUUID(),task=UUID.randomUUID();
    private final LocalDateTime at=LocalDateTime.of(2026,10,13,10,0);

    @Test void occurrenceLookupKeepsSourceTimeIdentityWithoutAddingStatusOrOrder() throws Exception {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{
            assertThat(call.getArgument(0,String.class)).isEqualTo("select id from work_tasks where farm_id=? and care_schedule_id=? and scheduled_at=?");
            assertThat(List.of(call.getArguments()).subList(2,5)).containsExactly(farm,source,at);
            var row=mock(ResultSet.class);when(row.getObject(1,UUID.class)).thenReturn(task);
            return List.of(call.getArgument(1,RowMapper.class).mapRow(row,0));
        });
        assertThat(new WorkTaskRepository(mock(OperationsRepository.class),jdbc).sourceOccurrenceIds(farm,SourceType.CARE,source,at)).containsExactly(task);
    }

    @Test void feedingResultAndPendingCancellationRetainOnlyOriginalPredicates() {
        var jdbc=mock(JdbcTemplate.class);var repo=new WorkTaskRepository(mock(OperationsRepository.class),jdbc);
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),any(Object[].class))).thenReturn(true);
        assertThat(repo.activeFeedingResultExists(farm,source,at)).isTrue();
        repo.pendingSourceTaskIds(farm,SourceType.FEEDING,source);
        verify(jdbc).queryForObject("select exists(select 1 from daily_feed_logs where farm_id=? and schedule_id=? and occurrence_at=? and status='ACTIVE')",Boolean.class,farm,source,at);
        verify(jdbc).query(eq("select id from work_tasks where farm_id=? and feeding_schedule_id=? and status in ('PLANNED','IN_PROGRESS')"),any(RowMapper.class),eq(farm),eq(source));
    }

    @Test void vaccinationLookupRetainsAllAggregateStatesAndNullableRowMapping() throws Exception {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{
            assertThat(call.getArgument(0,String.class)).isEqualTo("select id from work_tasks where farm_id=? and vaccination_schedule_id=?");
            assertThat(List.of(call.getArguments()).subList(2,4)).containsExactly(farm,source);
            var row=mock(ResultSet.class);when(row.getObject(1,UUID.class)).thenReturn(task);
            return List.of(call.getArgument(1,RowMapper.class).mapRow(row,0));
        });
        assertThat(new WorkTaskRepository(mock(OperationsRepository.class),jdbc).vaccinationTaskIds(farm,source)).containsExactly(task);
    }

    @Test void standaloneReservationDoesNotIncrementTaskVersionOrAddOptimisticPredicate() {
        var jdbc=mock(JdbcTemplate.class);UUID slot=UUID.randomUUID();var window=new Window(at,at.plusHours(1));
        new WorkTaskRepository(mock(OperationsRepository.class),jdbc).reserveInitialTiming(farm,task,slot,window,7);
        verify(jdbc).update("update work_tasks set time_slot_id=?,timing_state='RESERVED',planned_starts_at=?,planned_ends_at=?,time_plan_version=? where farm_id=? and id=?",
                slot,at,at.plusHours(1),7L,farm,task);
    }

    @Test void currentRoleReadsLiveActiveMembershipEnabledUserAndActiveFarm() {
        var jdbc=mock(JdbcTemplate.class);UUID actor=UUID.randomUUID();
        when(jdbc.queryForObject(anyString(),eq(String.class),any(Object[].class))).thenReturn("WORKER");
        assertThat(new WorkTaskRepository(mock(OperationsRepository.class),jdbc).currentActorRole(farm,actor)).isEqualTo("WORKER");
        verify(jdbc).queryForObject("""
                select m.farm_role from farm_memberships m join users u on u.id=m.user_id
                join farms f on f.id=m.farm_id where m.farm_id=? and m.user_id=?
                and m.status='ACTIVE' and u.enabled=true and f.status='ACTIVE'
                """,String.class,farm,actor);
    }

    @Test void schedulerQueriesRetainFarmLockThenOwnerSelectionWithoutNewEnabledOrOrderRules() throws Exception {
        var jdbc=mock(JdbcTemplate.class);UUID owner=UUID.randomUUID();
        when(jdbc.query(anyString(),any(RowMapper.class),any(Object[].class))).thenAnswer(call->{
            assertThat(call.getArguments()[2]).isEqualTo(farm);
            var row=mock(ResultSet.class);
            when(row.getString("status")).thenReturn("ACTIVE");
            when(row.getObject("user_id",UUID.class)).thenReturn(owner);
            return List.of(call.getArgument(1,RowMapper.class).mapRow(row,0));
        });
        var repo=new MaterializeRepository(jdbc,mock(OperationsClock.class),mock(WorkTimeRepository.class));
        assertThat(repo.farmStatusesForUpdate(farm)).containsExactly("ACTIVE");assertThat(repo.activeOwner(farm)).isEqualTo(owner);
        var order=inOrder(jdbc);
        order.verify(jdbc).query(eq("SELECT status FROM farms WHERE id=? FOR UPDATE"),any(RowMapper.class),eq(farm));
        order.verify(jdbc).query(eq("SELECT user_id FROM farm_memberships WHERE farm_id=? AND farm_role='FARM_OWNER' AND status='ACTIVE' LIMIT 1"),any(RowMapper.class),eq(farm));
    }

    @Test void missingOrInactiveFarmSkipsOwnerSourceReadsAndSideEffects() {
        var repo=mock(MaterializeRepository.class);var operations=mock(OperationsRepository.class);
        var notifications=mock(WorkNotificationRepository.class);var sync=mock(OperationsChangePublisher.class);var times=mock(WorkTimeService.class);
        when(repo.farmStatusesForUpdate(farm)).thenReturn(List.of("INACTIVE"));
        assertThat(new WorkTaskMaterializationService(repo,operations,notifications,sync,times,mock(FarmSubscriptionAccess.class))
                .materializeFarmWindow(farm,at.toLocalDate(),at.toLocalDate())).isZero();
        verify(repo,never()).activeOwner(any());verify(repo,never()).schedulerSourcesPage(any(),any(),any(),any());
        verifyNoInteractions(operations,notifications,sync,times);
    }

    @Test void nightlySchedulerContinuesAfterOneFarmFailsAndUsesBusinessCalendarWindow() {
        var repo=mock(MaterializeRepository.class);var materializer=mock(WorkTaskMaterializationService.class);var clock=mock(OperationsClock.class);
        UUID second=UUID.randomUUID();LocalDate today=at.toLocalDate();
        when(repo.activeFarmIds()).thenReturn(List.of(farm,second));when(clock.now()).thenReturn(at);
        when(materializer.materializeFarmWindow(farm,today,today.plusDays(1))).thenThrow(new IllegalStateException("failed"));
        new WorkTaskScheduledService(repo,materializer,clock).scheduleNightlyMaterialization();
        var order=inOrder(materializer);
        order.verify(materializer).materializeFarmWindow(farm,today,today.plusDays(1));
        order.verify(materializer).materializeFarmWindow(second,today,today.plusDays(1));
    }

    @Test void activeFarmEnumerationKeepsOriginalUnorderedActiveOnlyQuery() {
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForList("SELECT id FROM farms WHERE status = 'ACTIVE'",UUID.class)).thenReturn(List.of(farm));
        assertThat(new MaterializeRepository(jdbc,mock(OperationsClock.class),mock(WorkTimeRepository.class)).activeFarmIds())
                .containsExactly(farm);
        verify(jdbc).queryForList("SELECT id FROM farms WHERE status = 'ACTIVE'",UUID.class);
    }
}
