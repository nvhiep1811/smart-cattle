package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture.Actor;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmWorkerProfileConcurrencyIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private int raw(Actor a, UUID membership, boolean changeStatus) throws Exception {
        String path = changeStatus ? route(a, membership).replace("/profile", "/status") : route(a, membership);
        String request = changeStatus ? "{\"active\":false,\"expectedVersion\":0}" : body("New alias", 0);
        return mvc.perform(patch(path).header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                .contentType("application/json").content(request)).andReturn().getResponse().getStatus();
    }

    @Test void profileAndStatusUpdatesHaveOneWinnerForSameVersion() throws Exception {
        Actor a = owner(), w = worker(a);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> { start.await(); return raw(a, w.membership(), false); });
            var second = executor.submit(() -> { start.await(); return raw(a, w.membership(), true); });
            start.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        var row = memberRow(w.membership());
        assertThat(row.get("version")).isEqualTo(1L);
        boolean aliasWon = row.get("farm_display_name") != null;
        assertThat(row.get("status")).isEqualTo(aliasWon ? "ACTIVE" : "DISABLED");
        assertThat(audits(w.membership())).isEqualTo(aliasWon ? 1 : 0);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where source_id=?", Integer.class,
                w.membership())).isEqualTo(1);
    }

    @Test void revokedOwnerWaitingForFarmLockCannotUpdateProfile() throws Exception {
        Actor a = owner(), w = worker(a);
        try (var connection = Objects.requireNonNull(jdbc.getDataSource()).getConnection();
             var executor = Executors.newSingleThreadExecutor()) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("select id from farms where id=? for update")) {
                statement.setObject(1, a.farm());
                statement.executeQuery().close();
            }
            var started = new CountDownLatch(1);
            var request = executor.submit(() -> { started.countDown(); return raw(a, w.membership(), false); });
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                boolean waiting = false;
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                while (System.nanoTime() < deadline) {
                    waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                            select exists(select 1 from pg_stat_activity where datname=current_database()
                            and wait_event_type='Lock' and query like 'SELECT id FROM farms WHERE id=%FOR UPDATE%')
                            """, Boolean.class));
                    if (waiting) break;
                    Thread.sleep(25);
                }
                assertThat(waiting).as("profile waited for farm lock before revocation").isTrue();
                try (var statement = connection.prepareStatement("update farm_memberships set status='DISABLED' where id=?")) {
                    statement.setObject(1, a.membership());
                    statement.executeUpdate();
                }
                connection.commit();
                assertThat(request.get(10, TimeUnit.SECONDS)).isEqualTo(403);
            } finally { connection.rollback(); }
        }
        assertThat(memberRow(w.membership()).get("version")).isEqualTo(0L);
        assertThat(audits(w.membership())).isZero();
    }

    @Test void auditFailureRollsBackAliasAndVersion() throws Exception {
        Actor a = owner(), w = worker(a);
        String schema = jdbc.queryForObject("select current_schema()", String.class);
        assertThat(schema).matches("agent_quota_it_[a-f0-9]{32}");
        String constraint = "profile_failure_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("alter table " + schema + ".operations_audit_logs add constraint " + constraint
                + " check (source_id <> '" + w.membership() + "'::uuid) not valid");
        try { profile(a, w.membership(), body("New alias", 0), 409); }
        finally { jdbc.execute("alter table " + schema + ".operations_audit_logs drop constraint " + constraint); }
        assertThat(memberRow(w.membership()).get("version")).isEqualTo(0L);
        assertThat(memberRow(w.membership()).get("farm_display_name")).isNull();
        assertThat(audits(w.membership())).isZero();
        profile(a, w.membership(), body("New alias", 0), 200);
    }
}
