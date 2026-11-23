package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture.Actor;

import java.sql.Connection;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"app.farm-creation.enabled=true", "app.farm-creation.max-owned-farms=5"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MultiFarmCreationConcurrencyIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired DataSource dataSource;

    @Test void duplicateKeysAcrossDifferentSourceFarmsCreateOnlyOneFarm() throws Exception {
        Actor first = actor("FARM_OWNER"), second = additional(first, "ACTIVE", "ACTIVE");
        String key = UUID.randomUUID().toString();
        var result = race(() -> create(first, key, "{\"name\":\"Once\"}").andReturn(),
                () -> create(second, key, "{\"name\":\"Once\"}").andReturn());
        assertThat(result).allSatisfy(response -> assertThat(response.getResponse().getStatus()).isEqualTo(201));
        assertThat(json.readTree(result[0].getResponse().getContentAsString()).path("data"))
                .isEqualTo(json.readTree(result[1].getResponse().getContentAsString()).path("data"));
        assertThat(owned(first)).isEqualTo(3);
    }

    @Test void lastSlotCannotBeClaimedTwiceAcrossDifferentSourceFarms() throws Exception {
        Actor first = actor("FARM_OWNER"), second = additional(first, "ACTIVE", "ACTIVE");
        additional(first, "ACTIVE", "ACTIVE"); additional(first, "SUSPENDED", "ACTIVE");
        var result = race(() -> create(first, UUID.randomUUID().toString(), "{\"name\":\"A\"}").andReturn(),
                () -> create(second, UUID.randomUUID().toString(), "{\"name\":\"B\"}").andReturn());
        assertThat(result).extracting(r -> r.getResponse().getStatus()).containsExactlyInAnyOrder(201, 409);
        assertThat(owned(first)).isEqualTo(5);
    }

    @Test void replayDoesNotLockTheOtherExistingFarmAfterTheAccountLock() throws Exception {
        Actor first = actor("FARM_OWNER");
        String key = UUID.randomUUID().toString(), body = "{\"name\":\"Second\"}";
        var result = data(create(first, key, body));
        Actor second = new Actor(first.user(), UUID.fromString(result.path("farmId").asString()),
                UUID.fromString(result.path("membershipId").asString()), first.bearer());
        try (var pool = Executors.newFixedThreadPool(2); var held = dataSource.getConnection()) {
            held.setAutoCommit(false);
            execute(held, "SELECT id FROM users WHERE id=? FOR UPDATE", first.user());
            Future<MvcResult> a = pool.submit(() -> create(first, key, body).andReturn());
            awaitBlocked(1);
            Future<MvcResult> b = pool.submit(() -> create(second, key, body).andReturn());
            awaitBlocked(2);
            held.commit();
            assertThat(a.get(20, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(201);
            assertThat(b.get(20, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(201);
        }
        assertThat(owned(first)).isEqualTo(2);
    }

    @Test void sourceMembershipRevokedWhileWaitingCannotCreate() throws Exception {
        Actor actor = actor("FARM_OWNER");
        try (var pool = Executors.newSingleThreadExecutor(); var held = dataSource.getConnection()) {
            held.setAutoCommit(false);
            execute(held, "SELECT id FROM farms WHERE id=? FOR UPDATE", actor.farm());
            var future = pool.submit(() -> create(actor, UUID.randomUUID().toString(), "{\"name\":\"Denied\"}").andReturn());
            awaitBlocked(1);
            execute(held, "UPDATE farm_memberships SET status='DISABLED' WHERE id=?", actor.membership());
            held.commit();
            assertThat(future.get(20, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(403);
        }
        assertThat(owned(actor)).isEqualTo(1);
    }

    @Test void disabledAccountAndRotatedTokenDuringAccountLockWaitAreRejected() throws Exception {
        for (String change : new String[]{"enabled=false", "token_version=token_version+1"}) {
            Actor actor = actor("FARM_OWNER");
            try (var pool = Executors.newSingleThreadExecutor(); var held = dataSource.getConnection()) {
                held.setAutoCommit(false);
                execute(held, "SELECT id FROM users WHERE id=? FOR UPDATE", actor.user());
                var future = pool.submit(() -> create(actor, UUID.randomUUID().toString(), "{\"name\":\"Denied\"}").andReturn());
                awaitBlocked(1);
                execute(held, "UPDATE users SET " + change + " WHERE id=?", actor.user());
                held.commit();
                assertThat(future.get(20, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(401);
            }
            assertThat(owned(actor)).isEqualTo(1);
        }
    }

    private MvcResult[] race(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return first.call(); });
            var b = pool.submit(() -> { start.await(); return second.call(); });
            start.countDown();
            return new MvcResult[]{a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)};
        }
    }

    private void awaitBlocked(int minimum) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            int count = FreshPgActivity.queryForObject(jdbc, """
                    SELECT count(*) FROM pg_stat_activity WHERE usename=current_user
                    AND datname=current_database() AND wait_event_type='Lock'
                    """, Integer.class);
            if (count >= minimum) return;
            Thread.sleep(25);
        }
        throw new AssertionError("Creation did not reach the controlled PostgreSQL lock wait");
    }

    private void execute(Connection connection, String sql, UUID id) throws Exception {
        try (var statement = connection.prepareStatement(sql)) { statement.setObject(1, id); statement.execute(); }
    }
}
