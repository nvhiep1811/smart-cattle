package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;

import java.sql.SQLException;
import java.lang.reflect.InvocationTargetException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Rule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Slot;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import java.util.Optional;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import org.flywaydb.core.api.FlywayException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Migration and race proof in a UUID-owned schema, without application or provider startup. */
class WorkTimeMigrationIntegrationTest {
    private DriverManagerDataSource root;
    private DriverManagerDataSource scoped;
    private JdbcTemplate jdbc;
    private String schema;
    private UUID farm, member, user, legacyTask;
    private List<Map<String, Object>> before;

    @BeforeEach void legacyFixture() {
        String url = DedicatedTestDatabase.requireConfiguredTarget();
        assertThat(DedicatedTestDatabase.requireTarget(url).getRawQuery()).isNull();
        root = new DriverManagerDataSource(url, System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD"));
        schema = "work_time_" + UUID.randomUUID().toString().replace("-", "");
        Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").target("99").load().migrate();
        scoped = new DriverManagerDataSource(url + "?currentSchema=" + schema,
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD"));
        jdbc = new JdbcTemplate(scoped);
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("smartcattle_test");
        farm = UUID.randomUUID(); user = UUID.randomUUID(); member = UUID.randomUUID(); legacyTask = UUID.randomUUID();
        jdbc.update("insert into users(id,username,email,password) values (?,?,?,'fixture-no-login')", user, "wt" + user, user + "@example.test");
        jdbc.update("insert into farms(id,name) values (?,'Work time fixture')", farm);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FARM_OWNER','ACTIVE')", member, farm, user);
        jdbc.update("""
                insert into work_tasks(id,farm_id,assigned_membership_id,scheduled_at,due_at,title,priority,status,created_by)
                values (?,?,?,'2026-10-10 10:00','2026-10-10 10:00','Legacy no duration','NORMAL','PLANNED',?)
                """, legacyTask, farm, member, user);
        before = jdbc.queryForList("select id,scheduled_at,due_at,created_at,updated_at,status,version from work_tasks");
    }

    private void upgrade() {
        Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").load().migrate();
        assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=? and table_name='work_time_slots'", Integer.class, schema))
                .as("Occupancy migration creates concrete slot table").isEqualTo(1);
    }

    @AfterEach void removeOnlyOwnedSchema() {
        if (root != null && schema != null) {
            assertThat(schema).matches("work_time_[a-f0-9]{32}");
            new JdbcTemplate(root).execute("drop schema if exists " + schema + " cascade");
        }
    }

    @Test void upgradePreservesLegacyAndDoesNotInferDurationFromDueAt() {
        upgrade();
        assertThat(jdbc.queryForList("select id,scheduled_at,due_at,created_at,updated_at,status,version from work_tasks")).isEqualTo(before);
        assertThat(jdbc.queryForObject("select timing_state from work_tasks where id=?", String.class, legacyTask)).isEqualTo("UNSCHEDULED");
        assertThat(jdbc.queryForObject("select time_slot_id from work_tasks where id=?", UUID.class, legacyTask)).isNull();
        assertThat(jdbc.queryForObject("select planned_starts_at from work_tasks where id=?", Object.class, legacyTask)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from work_time_plans", Integer.class)).isZero();
    }

    @Test void failedAdditiveMigrationRollsBackTablesAndLegacyMetadata() throws Exception {
        Path fixture = Files.createTempDirectory("smartcattle-wt-migration-");
        Path script = fixture.resolve("V100__intentional_rollback_probe.sql");
        try (var resource = getClass().getResourceAsStream("/db/migration/V100__work_assignment_time_plans.sql")) {
            assertThat(resource).isNotNull();
            Files.writeString(script, new String(resource.readAllBytes(), StandardCharsets.UTF_8) + "\nSELECT 1/0;\n");
            assertThatThrownBy(() -> Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                    .locations("filesystem:" + fixture).validateOnMigrate(false).load().migrate())
                    .isInstanceOf(FlywayException.class).hasMessageContaining("division by zero");
            assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema=? and table_name='work_time_slots'", Integer.class, schema))
                    .isZero();
            assertThat(jdbc.queryForObject("select max(version::int) from flyway_schema_history where success and version is not null", Integer.class)).isEqualTo(99);
            assertThat(jdbc.queryForList("select id,scheduled_at,due_at,created_at,updated_at,status,version from work_tasks")).isEqualTo(before);
        } finally {
            Files.deleteIfExists(script); Files.deleteIfExists(fixture);
        }
    }

    private UUID plan(UUID task, UUID ownerMember) {
        UUID plan = UUID.randomUUID();
        jdbc.update("""
                insert into work_time_plans(id,farm_id,work_task_id,assigned_membership_id,first_date,last_date,start_time,duration_minutes,daily,effective_from)
                values (?,?,?,?,'2026-10-10','2026-10-10','10:00',60,false,'2026-10-10')
                """, plan, farm, task, ownerMember);
        return plan;
    }
    private UUID task() {
        UUID task = UUID.randomUUID();
        jdbc.update("""
                insert into work_tasks(id,farm_id,assigned_membership_id,scheduled_at,due_at,title,priority,status,created_by)
                values (?,?,?,'2026-10-10 10:00','2026-10-10 12:00','Other task','NORMAL','PLANNED',?)
                """, task, farm, member, user);
        return task;
    }
    private void slot(UUID plan, UUID ownerMember, String start, String end) {
        jdbc.update("""
                insert into work_time_slots(id,farm_id,plan_id,assigned_membership_id,occurrence_at,starts_at,ends_at,state)
                values (?,?,?,?,?::timestamp,?::timestamp,?::timestamp,'RESERVED')
                """, UUID.randomUUID(), farm, plan, ownerMember, start, start, end);
    }

    @Test void exclusionKeepsAdjacentSlotsAndRejectsOverlapAndCrossTenantOwner() {
        upgrade();
        UUID a = plan(legacyTask, member), b = plan(task(), member);
        slot(a, member, "2026-10-10 10:00", "2026-10-10 11:00");
        slot(b, member, "2026-10-10 11:00", "2026-10-10 12:00");
        assertThatThrownBy(() -> slot(b, member, "2026-10-10 10:30", "2026-10-10 11:30"))
                .isInstanceOf(DataIntegrityViolationException.class).hasRootCauseInstanceOf(SQLException.class);
        jdbc.update("update work_time_slots set state='RELEASED' where plan_id=?", a);
        slot(a, member, "2026-10-10 10:30", "2026-10-10 11:00");
        UUID otherFarm = UUID.randomUUID();
        jdbc.update("insert into farms(id,name) values (?,'Other tenant')", otherFarm);
        assertThatThrownBy(() -> jdbc.update("update work_time_slots set farm_id=? where plan_id=?", otherFarm, a))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> slot(b, member, "2026-10-11 10:00", "2026-10-11 10:00"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void concurrentSameMemberReservationHasOneCommitAndOneExclusionViolation() throws Exception {
        upgrade();
        UUID a = plan(legacyTask, member), b = plan(task(), member);
        CountDownLatch firstInserted = new CountDownLatch(1), releaseFirst = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                try (var connection = scoped.getConnection()) {
                    connection.setAutoCommit(false);
                    try (var statement = connection.prepareStatement("insert into work_time_slots(id,farm_id,plan_id,assigned_membership_id,occurrence_at,starts_at,ends_at,state) values (?,?,?,?,'2026-10-10 10:00','2026-10-10 10:00','2026-10-10 11:00','RESERVED')")) {
                        statement.setObject(1, UUID.randomUUID()); statement.setObject(2, farm); statement.setObject(3, a); statement.setObject(4, member);
                        statement.executeUpdate(); firstInserted.countDown();
                        if (!releaseFirst.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test latch expired");
                        connection.commit(); return "committed";
                    }
                }
            });
            assertThat(firstInserted.await(10, TimeUnit.SECONDS)).isTrue();
            var second = workers.submit(() -> {
                try { slot(b, member, "2026-10-10 10:30", "2026-10-10 11:30"); return "committed"; }
                catch (DataIntegrityViolationException failure) {
                    return ((SQLException) failure.getRootCause()).getSQLState();
                }
            });
            releaseFirst.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo("committed");
            assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo("23P01");
            assertThat(jdbc.queryForObject("select count(*) from work_time_slots where state='RESERVED'", Integer.class)).isEqualTo(1);
        } finally { releaseFirst.countDown(); }
    }

    private Object invoke(Object repository, String method, Class<?>[] types, Object... arguments) {
        try { return repository.getClass().getMethod(method, types).invoke(repository, arguments); }
        catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException cause) throw cause;
            throw new AssertionError(failure.getCause());
        } catch (ReflectiveOperationException failure) { throw new AssertionError("Missing repository contract", failure); }
    }

    @Test void repositoryPreservesTenantVersionAndReleasedOccurrence() throws Exception {
        upgrade();
        Class<?> type;
        try { type = Class.forName("com.smartcattle.core_service.domain.operations.work.WorkTimeRepository"); }
        catch (ClassNotFoundException missing) { throw new AssertionError("Missing occupancy repository", missing); }
        Object repository = type.getConstructor(JdbcTemplate.class).newInstance(jdbc);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(scoped));
        LocalDate day = LocalDate.of(2026, 10, 10);
        Plan requested = new Plan(UUID.randomUUID(), farm, new SourceRef(SourceType.STANDALONE, legacyTask), member,
                new Rule(day, day, LocalTime.of(10, 0), 60, false), day, 0, null);
        Plan saved = tx.execute(status -> (Plan) invoke(repository, "savePlan", new Class<?>[]{Plan.class, long.class}, requested, 0L));
        assertThat(saved.version()).isEqualTo(1);
        assertThat(invoke(repository, "planForSource", new Class<?>[]{UUID.class, SourceRef.class},
                UUID.randomUUID(), requested.source())).isEqualTo(Optional.empty());
        assertThat(invoke(repository, "activePlansForMembers",
                new Class<?>[]{UUID.class, List.class, LocalDate.class, LocalDate.class}, farm, List.of(member), day, day))
                .isEqualTo(Map.of(member, List.of(saved)));
        assertThatThrownBy(() -> tx.execute(status -> invoke(repository, "savePlan", new Class<?>[]{Plan.class, long.class}, requested, 0L)))
                .isInstanceOf(RuntimeException.class);
        Window window = new Window(day.atTime(10, 0), day.atTime(11, 0));
        Slot slot = tx.execute(status -> (Slot) invoke(repository, "reserveSlot",
                new Class<?>[]{UUID.class, UUID.class, UUID.class, UUID.class, LocalDateTime.class, Window.class},
                farm, saved.id(), null, member, day.atTime(10, 0), window));
        assertThat(invoke(repository, "slotsOverlapping", new Class<?>[]{UUID.class, UUID.class, Window.class}, farm, member, window))
                .isEqualTo(List.of(slot));
        tx.executeWithoutResult(status -> invoke(repository, "releaseSlot", new Class<?>[]{UUID.class, UUID.class}, UUID.randomUUID(), slot.id()));
        assertThat(invoke(repository, "slotsOverlapping", new Class<?>[]{UUID.class, UUID.class, Window.class}, farm, member, window))
                .isEqualTo(List.of(slot));
        tx.executeWithoutResult(status -> invoke(repository, "releaseSlot", new Class<?>[]{UUID.class, UUID.class}, farm, slot.id()));
        assertThat(invoke(repository, "slotsOverlapping", new Class<?>[]{UUID.class, UUID.class, Window.class}, farm, member, window))
                .isEqualTo(List.of());
        assertThat(invoke(repository, "releasedOccurrence",
                new Class<?>[]{UUID.class, UUID.class, LocalDate.class, Window.class}, farm, saved.id(), day, window))
                .isEqualTo(true);
        assertThat(invoke(repository, "releasedOccurrence",
                new Class<?>[]{UUID.class, UUID.class, LocalDate.class, Window.class}, UUID.randomUUID(), saved.id(), day, window))
                .isEqualTo(false);
    }
}
