package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeAvailabilityService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityQuery;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityState;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.ExecutionRound;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.MemberAvailability;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Rule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.domain.operations.work.WorkTimeRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Run only via the parent's isolated PostgreSQL test runner. All fixtures roll back. */
@SpringBootTest
@Transactional
class WorkTimeAvailabilityBatchIntegrationTest extends WorkTaskTestSupport {
    private static final LocalDate DAY = LocalDate.of(2090, 1, 2);
    private static final LocalDateTime START = DAY.atTime(8, 0);
    @Autowired WorkTimeRepository times;
    @Autowired WorkTimeService policy;
    @Autowired WorkTimeAvailabilityService availability;
    @Autowired OperationsRepository operations;

    @Test void realSqlCountStaysConstantForManyEmployeesAndManyMissingFeedingHistories() {
        var f = fixture();
        var members = new ArrayList<>(List.of(f.ownerMember(), f.workerMember()));
        for (int i = 0; i < 18; i++) members.add(employee(f));
        for (UUID member : members) {
            for (int i = 0; i < 3; i++) {
                var plan = feedingPlan(f, member, member, DAY.plusDays(2), LocalTime.of(8, 0), 60, null);
                history(f, plan, member, DAY.minusDays(1), DAY.plusDays(1), 1);
            }
            legacyTask(f, member, START, true);
        }
        var one = countedPage(f, 1);
        var many = countedPage(f, 20);
        assertThat(one.queries()).isEqualTo(8);
        assertThat(many.queries()).isEqualTo(8);
        assertThat(many.page().page().totalElements()).isEqualTo(20);
        assertThat(many.page().items()).hasSize(20).allSatisfy(item -> {
            assertThat(item.state()).isEqualTo(AvailabilityState.UNVERIFIED);
            assertThat(item.unknownTotal()).isEqualTo(1); // missing + replan must deduplicate
            assertThat(item.busyTotal()).isEqualTo(3);
            assertThat(item.nextFreeStart()).isNull();
        });
    }

    @Test void priorCoverageKeepsHistoryAssigneesAndGapsWithoutLeakingAnotherFarm() {
        var f = fixture();
        var other = fixture();
        var covered = feedingPlan(f, f.workerMember(), f.workerMember(), DAY.plusDays(2), LocalTime.of(8, 0), 60, null);
        history(f, covered, f.ownerMember(), DAY.minusDays(1), DAY.plusDays(1), 1);
        var gap = feedingPlan(f, f.workerMember(), f.workerMember(), DAY.plusDays(2), LocalTime.of(10, 0), 60, null);
        history(f, gap, f.workerMember(), DAY.minusDays(1), DAY.minusDays(1), 1);
        history(f, gap, f.workerMember(), DAY.plusDays(1), DAY.plusDays(1), 2);
        var foreign = feedingPlan(other, other.workerMember(), other.workerMember(), DAY, LocalTime.of(8, 0), 60, null);
        legacyTask(other, other.workerMember(), START, true);
        var members = List.of(f.workerMember(), f.ownerMember(), other.workerMember());
        var known = times.priorCoverageKnownForMembers(f.farm(), members, DAY, DAY);
        assertThat(known).containsExactly(covered.source());
        assertThat(policy.unknownSourcesForMembers(f.farm(), members, DAY, DAY).get(f.workerMember()))
                .containsExactly(gap.source());
        var plans = times.activePlansForMembers(f.farm(), members, DAY, DAY);
        assertThat(plans).doesNotContainKey(other.workerMember());
        assertThat(plans.values().stream().flatMap(List::stream)).noneMatch(p -> p.source().equals(foreign.source()));
        for (UUID member : List.of(f.workerMember(), f.ownerMember())) {
            assertThat(plans.getOrDefault(member, List.of())).containsExactlyElementsOf(times.activePlansForMember(f.farm(), member, DAY, DAY));
            assertThat(policy.unknownSourcesForMembers(f.farm(), members, DAY, DAY).get(member))
                    .containsExactlyElementsOf(policy.unknownSources(f.farm(), member, DAY, DAY));
        }
        var owner = read(f, f.ownerMember(), START, START.plusHours(1), START.plusHours(4), null);
        assertThat(owner.state()).isEqualTo(AvailabilityState.CONFLICT);
        assertThat(owner.busyTotal()).isEqualTo(1);
        assertThat(owner.nextFreeStart()).isEqualTo(START.plusHours(1));
        assertThat(read(f, f.workerMember(), START, START.plusHours(1), START.plusHours(4), null).state())
                .isEqualTo(AvailabilityState.UNVERIFIED);
    }

    @Test void sharedRoundDeduplicatesAcrossMidnightAndReleasedOccurrenceDoesNotReserveTime() {
        var f = fixture();
        // A DST transition date still uses business-local clocks, never system timezone conversion.
        var day = LocalDate.of(2026, 3, 29);
        var rule = new Rule(day.minusDays(1), null, LocalTime.of(23, 30), 120, true);
        var round = times.createRound(new ExecutionRound(UUID.randomUUID(), f.farm(), f.workerMember(), rule, rule.firstDate(), 0));
        feedingPlan(f, f.workerMember(), f.workerMember(), rule.firstDate(), rule.startTime(), 120, round.id());
        feedingPlan(f, f.workerMember(), f.workerMember(), rule.firstDate(), rule.startTime(), 120, round.id());
        var start = day.atTime(0, 30);
        var occurrence = rule.occurrence(day.minusDays(1));
        var slot = times.reserveSlot(f.farm(), null, round.id(), f.workerMember(), occurrence.startsAt(), occurrence);
        var busy = read(f, f.workerMember(), start, start.plusMinutes(30), start.plusHours(3), null);
        assertThat(busy.state()).isEqualTo(AvailabilityState.CONFLICT);
        assertThat(busy.busyTotal()).isEqualTo(1);
        assertThat(busy.busy().getFirst().executionRoundId()).isEqualTo(round.id());
        assertThat(busy.busy().getFirst().window()).isEqualTo(new Window(day.minusDays(1).atTime(23, 30), day.atTime(1, 30)));
        assertThat(busy.nextFreeStart()).isEqualTo(day.atTime(1, 30));
        times.releaseSlot(f.farm(), slot.id());
        var free = read(f, f.workerMember(), start, start.plusMinutes(30), start.plusHours(3), null);
        assertThat(free.state()).isEqualTo(AvailabilityState.AVAILABLE);
        assertThat(free.busy()).isEmpty();
        assertThat(free.nextFreeStart()).isEqualTo(start);
    }

    @Test void editingExcludesOnlyItsOwnPlanSlotsAndUnknownDiagnosticsAndChecksFarm() {
        var f = fixture();
        var other = fixture();
        var plan = standalone(f, f.workerMember(), START, START.plusHours(1));
        times.reserveSlot(f.farm(), plan.id(), null, f.workerMember(), START, plan.standaloneWindow());
        var edited = read(f, f.workerMember(), START, START.plusHours(1), START.plusHours(4), plan.source());
        assertThat(edited.state()).isEqualTo(AvailabilityState.AVAILABLE);
        assertThat(edited.busyTotal()).isZero();
        UUID legacy = legacyTask(f, f.ownerMember(), START, false);
        var unknownEdited = read(f, f.ownerMember(), START, START.plusHours(1), START.plusHours(4), new SourceRef(SourceType.STANDALONE, legacy));
        assertThat(unknownEdited.availabilityVerified()).isTrue();
        assertThat(unknownEdited.unknownSources()).isEmpty();
        var foreign = standalone(other, other.workerMember(), START, START.plusHours(1));
        times.reserveSlot(other.farm(), foreign.id(), null, other.workerMember(), START, foreign.standaloneWindow());
        assertThat(times.slotsForMembersPeriod(f.farm(), List.of(f.workerMember(), other.workerMember()), START, START.plusHours(4)))
                .containsOnlyKeys(f.workerMember());
        assertThatThrownBy(() -> read(f, f.workerMember(), START, START.plusHours(1), START.plusHours(4), foreign.source()))
                .isInstanceOf(OperationsNotFoundException.class);
    }

    @Test void allSourceTypesKeepDatePaddingAndReplanDiagnostics() {
        var f = fixture();
        UUID barn = UUID.randomUUID(), care = UUID.randomUUID(), vaccination = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Batch',100,'ACTIVE')", barn, f.farm());
        jdbc.update("insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by) values (?,?,?,'Batch',?,'NORMAL',?,'IN_PROGRESS',?)",
                care, f.farm(), barn, START.plusDays(1), f.workerMember(), f.owner());
        jdbc.update("insert into vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,assigned_membership_id,status,created_by) values (?,?,'FARM','Batch','Batch','Batch',?,?,'PLANNED',?)",
                vaccination, f.farm(), DAY.minusDays(1), f.workerMember(), f.owner());
        var feeding = feedingPlan(f, f.workerMember(), f.workerMember(), DAY.plusDays(2), LocalTime.of(8, 0), 60, null);
        UUID task = legacyTask(f, f.workerMember(), START, true);
        var unknown = policy.unknownSourcesForMembers(f.farm(), List.of(f.workerMember()), DAY, DAY).get(f.workerMember());
        assertThat(unknown).containsExactlyInAnyOrder(new SourceRef(SourceType.STANDALONE, task), feeding.source(),
                new SourceRef(SourceType.CARE, care), new SourceRef(SourceType.VACCINATION, vaccination));
        var item = read(f, f.workerMember(), START, START.plusHours(1), START.plusHours(4), null);
        assertThat(item.unknownTotal()).isEqualTo(4);
        assertThat(item.nextFreeStart()).isNull();
    }

    @Test void responseCapsDoNotTruncatePolicyInputsOrDiagnosticTotals() {
        var f = fixture();
        for (int i = 0; i < 51; i++) standalone(f, f.workerMember(), START.plusMinutes(i), START.plusMinutes(i + 1));
        var busy = read(f, f.workerMember(), START, START.plusMinutes(1), START.plusHours(4), null);
        assertThat(busy.busy()).hasSize(50);
        assertThat(busy.busyTotal()).isEqualTo(51);
        assertThat(busy.busyTruncated()).isTrue();
        assertThat(busy.nextFreeStart()).isEqualTo(START.plusMinutes(51));
        for (int i = 0; i < 55; i++) legacyTask(f, f.workerMember(), START, false);
        var unknown = read(f, f.workerMember(), START, START.plusMinutes(1), START.plusHours(4), null);
        assertThat(unknown.state()).isEqualTo(AvailabilityState.UNVERIFIED);
        assertThat(unknown.unknownSources()).hasSize(50);
        assertThat(unknown.unknownTotal()).isEqualTo(55);
        assertThat(unknown.unknownTruncated()).isTrue();
        assertThat(unknown.nextFreeStart()).isNull();
    }

    @Test void slotSafetyCapIsPerEmployeeRatherThanSharedByThePage() {
        var f = fixture();
        var first = standalone(f, f.workerMember(), START, START.plusMinutes(1));
        var second = standalone(f, f.ownerMember(), START, START.plusMinutes(1));
        releasedSlots(f, first, 0, 5999);
        releasedSlots(f, second, 0, 5999);
        var members = List.of(f.workerMember(), f.ownerMember());
        var slots = times.slotsForMembersPeriod(f.farm(), members, START, START.plusHours(4));
        assertThat(slots.get(f.workerMember())).hasSize(6000);
        assertThat(slots.get(f.ownerMember())).hasSize(6000);
        releasedSlots(f, first, 6000, 10000);
        assertThatThrownBy(() -> times.slotsForMembersPeriod(f.farm(), members, START, START.plusHours(4)))
                .isInstanceOfSatisfying(WorkTimeConflictException.class, error -> {
                    assertThat(error.detail().membershipId()).isEqualTo(f.workerMember());
                    assertThat(error.detail().reason()).isEqualTo(WorkTimeConflictException.Reason.UNVERIFIED);
                });
    }

    @Test void planSafetyCapCombinesCurrentAndHistoryPerEmployee() {
        var f = fixture();
        bulkStandalonePlans(f, f.workerMember(), 6000);
        bulkStandalonePlans(f, f.ownerMember(), 6000);
        var recurring = feedingPlan(f, f.workerMember(), f.workerMember(), DAY, LocalTime.of(8, 0), 60, null);
        history(f, recurring, f.workerMember(), DAY.minusDays(1), DAY.minusDays(1), 1);
        var members = List.of(f.workerMember(), f.ownerMember());
        var rows = times.activePlansForMembers(f.farm(), members, DAY, DAY);
        assertThat(rows.get(f.workerMember())).hasSize(6002);
        assertThat(rows.get(f.ownerMember())).hasSize(6000);
        bulkStandalonePlans(f, f.workerMember(), 3998);
        assertThat(times.activePlansForMembers(f.farm(), members, DAY, DAY).get(f.workerMember())).hasSize(10000);
        bulkStandalonePlans(f, f.workerMember(), 1);
        assertThatThrownBy(() -> times.activePlansForMembers(f.farm(), members, DAY, DAY))
                .isInstanceOfSatisfying(WorkTimeConflictException.class, error -> {
                    assertThat(error.detail().membershipId()).isEqualTo(f.workerMember());
                    assertThat(error.detail().reason()).isEqualTo(WorkTimeConflictException.Reason.UNVERIFIED);
                });
    }

    private record Counted(PageResponse<MemberAvailability> page, int queries) { }

    private Counted countedPage(Fixture f, int size) {
        Connection original = DataSourceUtils.getConnection(jdbc.getDataSource());
        var count = new AtomicInteger();
        Connection counting = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class}, (proxy, method, args) -> {
            if (method.getName().equals("prepareStatement")) count.incrementAndGet();
            try { return method.invoke(original, args); }
            catch (InvocationTargetException error) { throw error.getCause(); }
        });
        try {
            var reader = new WorkTimeRepository(new JdbcTemplate(new SingleConnectionDataSource(counting, true)));
            var batchPolicy = new WorkTimeService(reader, null, null, null, null, null, null, null);
            var service = new WorkTimeAvailabilityService(mock(FarmCommandGuard.class), operations, reader, batchPolicy);
            return new Counted(service.availability(f.farm(), new AvailabilityQuery(START, START.plusHours(1), START.plusHours(4), null, 0, size, null, null)), count.get());
        } finally { DataSourceUtils.releaseConnection(original, jdbc.getDataSource()); }
    }

    private MemberAvailability read(Fixture f, UUID member, LocalDateTime start, LocalDateTime end, LocalDateTime until, SourceRef editing) {
        return as(f.owner(), () -> availability.availability(f.farm(), new AvailabilityQuery(start, end, until, member, 0, 100,
                editing == null ? null : editing.type(), editing == null ? null : editing.id())).items().getFirst());
    }

    private UUID employee(Fixture f) {
        UUID user = UUID.randomUUID(), member = UUID.randomUUID();
        jdbc.update("insert into users(id,username,email,password) values (?,?,?,'hash')", user, "batch_" + user, user + "@example.test");
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')", member, f.farm(), user);
        return member;
    }

    private UUID legacyTask(Fixture f, UUID member, LocalDateTime at, boolean replan) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into work_tasks(id,farm_id,title,status,priority,scheduled_at,due_at,assigned_membership_id,created_by,timing_state) values (?,?,'Batch','PLANNED','NORMAL',?,?,?,?,?)",
                id, f.farm(), at, at.plusHours(1), member, f.owner(), replan ? "REPLAN_REQUIRED" : "UNSCHEDULED");
        return id;
    }

    private Plan standalone(Fixture f, UUID member, LocalDateTime start, LocalDateTime end) {
        UUID id = legacyTask(f, member, start, false);
        return times.savePlan(new Plan(UUID.randomUUID(), f.farm(), new SourceRef(SourceType.STANDALONE, id), member,
                null, start.toLocalDate(), 0, null, new Window(start, end)), 0);
    }

    private Plan feedingPlan(Fixture f, UUID rawMember, UUID member, LocalDate effective, LocalTime clock, int minutes, UUID round) {
        UUID source = UUID.randomUUID(), barn = UUID.randomUUID(), type = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,100,'ACTIVE')", barn, f.farm(), "Batch-"+barn);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,?,'kg',1,'ACTIVE')", type, f.farm(), "Batch-"+type);
        LocalDate first = effective.isBefore(DAY.minusDays(1)) ? effective : DAY.minusDays(1);
        jdbc.update("insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,frequency,assigned_membership_id,status,created_by) values (?,?,?,?,1,?,?,'DAILY',?,'PLANNED',?)",
                source, f.farm(), barn, type, clock, first, rawMember, f.owner());
        return times.savePlan(new Plan(UUID.randomUUID(), f.farm(), new SourceRef(SourceType.FEEDING, source), member,
                new Rule(first, null, clock, minutes, true), effective, 0, round), 0);
    }

    private void history(Fixture f, Plan plan, UUID member, LocalDate first, LocalDate last, long version) {
        jdbc.update("insert into work_time_plan_history(id,farm_id,plan_id,assigned_membership_id,first_date,last_date,start_time,duration_minutes,daily,version) values (?,?,?,?,?,?,?,? ,true,?)",
                UUID.randomUUID(), f.farm(), plan.id(), member, first, last, plan.rule().startTime(), plan.rule().durationMinutes(), version);
    }

    private void releasedSlots(Fixture f, Plan plan, int first, int last) {
        jdbc.update("""
                insert into work_time_slots(id,farm_id,plan_id,assigned_membership_id,occurrence_at,starts_at,ends_at,state)
                select gen_random_uuid(),?,?,?,?::timestamp+i*interval '1 second',?::timestamp+i*interval '1 second',
                       ?::timestamp+(i+1)*interval '1 second','RELEASED' from generate_series(?,?) i
                """, f.farm(), plan.id(), plan.assignedMembershipId(), START, START, START, first, last);
    }

    private void bulkStandalonePlans(Fixture f, UUID member, int count) {
        jdbc.update("""
                with inserted as (
                    insert into work_tasks(id,farm_id,title,status,priority,scheduled_at,due_at,assigned_membership_id,created_by)
                    select gen_random_uuid(),?,'Batch cap','PLANNED','NORMAL',?::timestamp,?::timestamp,?,? from generate_series(1,?)
                    returning id,farm_id,assigned_membership_id,scheduled_at
                ) insert into work_time_plans(id,farm_id,work_task_id,assigned_membership_id,effective_from,version,standalone_starts_at,standalone_ends_at)
                  select gen_random_uuid(),farm_id,id,assigned_membership_id,scheduled_at::date,1,scheduled_at,scheduled_at+interval '1 minute' from inserted
                """, f.farm(), START, START.plusHours(1), member, f.owner(), count);
    }
}
