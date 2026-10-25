package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.platform.audit.PlatformAuditRepository;
import com.smartcattle.core_service.domain.platform.audit.PlatformAuditService;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

/** Deliberately no outer test transaction: the real service must create its own snapshot. */
@SpringBootTest
@WithMockUser(roles = "SUPER_ADMIN")
class PlatformAuditSnapshotIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PlatformAuditService service;
    @MockitoSpyBean PlatformAuditRepository repository;
    private User actor;

    @BeforeEach void setup() {
        String name = "audit_snapshot_" + UUID.randomUUID();
        actor = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
    }

    @AfterEach void cleanup() {
        reset(repository);
        if (actor != null) {
            jdbc.update("DELETE FROM service_plan_audit_logs WHERE actor_id=?", actor.getId());
            users.deleteById(actor.getId());
        }
    }

    private void insert(UUID id) {
        jdbc.update("""
                INSERT INTO service_plan_audit_logs(id,plan_id,actor_id,action,detail,created_at)
                VALUES (?,'00000000-0000-0000-0000-000000000001',?,'CHANGE_STATUS','{}'::jsonb,
                        '2026-01-01T00:00:00Z'::timestamptz)
                """, id, actor.getId());
    }

    @Test void listAndCountKeepSnapshotWhenAnotherTransactionCommitsBetweenThem() throws Exception {
        UUID original = UUID.randomUUID();
        insert(original);
        var executor = Executors.newSingleThreadExecutor();
        try {
            // Scheduling hook only: both list and count still run their real SQL.
            doAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(jdbc.queryForObject("SHOW transaction_read_only", String.class)).isEqualTo("on");
                assertThat(jdbc.queryForObject("SHOW transaction_isolation", String.class)).isEqualTo("repeatable read");
                executor.submit(() -> insert(UUID.randomUUID())).get(10, TimeUnit.SECONDS);
                return invocation.callRealMethod();
            }).when(repository).count(eq("SERVICE_PLAN"), isNull(), eq(actor.getId()));

            var page = service.list("SERVICE_PLAN", null, actor.getId(), 0, 20);
            assertThat(page.items()).extracting(item -> item.id()).containsExactly(original);
            assertThat(page.page().totalElements()).isEqualTo(1);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE actor_id=?",
                    Long.class, actor.getId())).isEqualTo(2);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void uuidBreaksTiesWithinTheSameSourceAndTimestampAcrossPages() {
        long prefix = UUID.randomUUID().getMostSignificantBits();
        UUID first = new UUID(prefix, 1L);
        UUID second = new UUID(prefix, 2L);
        insert(second);
        insert(first);
        var page0 = service.list("SERVICE_PLAN", null, actor.getId(), 0, 1);
        var page1 = service.list("SERVICE_PLAN", null, actor.getId(), 1, 1);
        assertThat(page0.items()).extracting(item -> item.id()).containsExactly(first);
        assertThat(page1.items()).extracting(item -> item.id()).containsExactly(second);
        assertThat(page0.page().totalElements()).isEqualTo(2);
        assertThat(page1.page().totalPages()).isEqualTo(2);
    }
}
