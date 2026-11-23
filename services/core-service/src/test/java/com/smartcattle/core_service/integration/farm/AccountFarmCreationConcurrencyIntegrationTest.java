package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Real transactions/lock waits: never wrap servlet commands in a test transaction. */
@SpringBootTest(properties = {"app.account-onboarding.enabled=true", "app.farm-creation.enabled=true"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AccountFarmCreationConcurrencyIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @BeforeAll static void activateTestPolicy(@Autowired JdbcTemplate jdbc) {
        jdbc.update("""
                UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,
                    manifest_sha256=?,captured_farm_count=0,activated_at=CURRENT_TIMESTAMP WHERE singleton
                """, "a".repeat(64));
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired DataSource database;

    @Test void twoRequestsForFirstFreeFarmCannotAllocateTwice() throws Exception {
        User owner = owner();
        String bearer = "Bearer " + tokens.generateToken(owner);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); return create(owner, bearer); });
            var second = pool.submit(() -> { start.await(); return create(owner, bearer); });
            start.countDown();
            assertThat(new int[]{first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(count("owner_free_allocations", "owner_user_id", owner.getId())).isEqualTo(1);
        assertThat(count("farm_memberships", "user_id", owner.getId())).isEqualTo(1);
        assertThat(count("farm_creation_receipts", "user_id", owner.getId())).isEqualTo(1);
    }

    @Test void accountRevokedWhileCreationWaitsCannotReceiveFarmOrFreeGrant() throws Exception {
        for (String change : new String[]{"enabled=false", "token_version=token_version+1"}) {
            User owner = owner();
            String bearer = "Bearer " + tokens.generateToken(owner);
            try (var pool = Executors.newSingleThreadExecutor(); var held = database.getConnection()) {
                held.setAutoCommit(false);
                try (var lock = held.prepareStatement("SELECT id FROM users WHERE id=? FOR UPDATE")) {
                    lock.setObject(1, owner.getId()); lock.execute();
                }
                var request = pool.submit(() -> create(owner, bearer));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                boolean blocked = false;
                while (System.nanoTime() < deadline) {
                    if (FreshPgActivity.queryForObject(jdbc, """
                            SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
                                AND usename=current_user AND wait_event_type='Lock'
                            """, Integer.class) > 0) { blocked = true; break; }
                    Thread.sleep(25);
                }
                assertThat(blocked).as("request reaches the controlled account lock").isTrue();
                try (var update = held.prepareStatement("UPDATE users SET " + change + " WHERE id=?")) {
                    update.setObject(1, owner.getId()); update.executeUpdate();
                }
                held.commit();
                assertThat(request.get(30, TimeUnit.SECONDS)).isEqualTo(401);
            }
            assertThat(count("owner_free_allocations", "owner_user_id", owner.getId())).isZero();
            assertThat(count("farm_memberships", "user_id", owner.getId())).isZero();
        }
    }

    @Test void failedEnrollmentRollsBackFarmGrantMembershipAndReceipt() throws Exception {
        User owner = owner();
        int farms = jdbc.queryForObject("SELECT count(*) FROM farms", Integer.class);
        jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE is_default=true");
        try {
            assertThat(create(owner, "Bearer " + tokens.generateToken(owner))).isEqualTo(503);
        } finally {
            jdbc.update("UPDATE service_plans SET status='ACTIVE' WHERE is_default=true");
        }
        assertThat(count("owner_free_allocations", "owner_user_id", owner.getId())).isZero();
        assertThat(count("farm_memberships", "user_id", owner.getId())).isZero();
        assertThat(count("farm_creation_receipts", "user_id", owner.getId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farms", Integer.class)).isEqualTo(farms);
    }

    private User owner() {
        String name = "owner_" + UUID.randomUUID();
        User user = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("test-only").build());
        jdbc.update("INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance) VALUES (?,?,'REGISTRATION')",
                user.getId(), user.getEmail());
        return user;
    }

    private int create(User user, String bearer) throws Exception {
        return mvc.perform(post("/farms").header("Authorization", bearer).header("Idempotency-Key", UUID.randomUUID())
                .with(request -> { request.setRemoteAddr(user.getId().toString()); return request; })
                .contentType("application/json").content("{\"name\":\"New farm\",\"activationMode\":\"FREE\"}"))
                .andReturn().getResponse().getStatus();
    }

    private int count(String table, String column, UUID user) {
        if (!Set.of("owner_free_allocations", "farm_memberships", "farm_creation_receipts").contains(table)
                || !Set.of("owner_user_id", "user_id").contains(column)) throw new IllegalArgumentException();
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + "=?", Integer.class, user);
    }
}
