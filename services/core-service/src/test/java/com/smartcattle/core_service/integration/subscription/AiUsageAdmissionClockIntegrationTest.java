package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Pending;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;

/** Real user-row lock waits and deterministic clock advancement; no provider or timing sleeps. */
class AiUsageAdmissionClockIntegrationTest extends AiUsageTestDatabase {
    @ParameterizedTest @ValueSource(strings = {"OFF", "OBSERVE", "ENFORCE"})
    void unknownKeyCrossingUtcMonthDuringAuthorizationCannotReserveOldMonth(String mode) throws Exception {
        usage = service(EnforcementMode.valueOf(mode));
        clock.set("2026-10-31T23:59:59Z");
        Object outcome = admitAfterUserLockWait(request(owner, key()), "2026-11-01T00:00:01Z");
        assertThat(outcome).isEqualTo("CONFLICT");
        assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_usage_buckets WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void purchasedCoverageExpiringDuringAuthorizationUsesCurrentDefaultPolicy() throws Exception {
        policy(0, 0);
        UUID plan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        jdbc.update("INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_snapshot,policy_revision,policy_origin) "
                + "VALUES (?,?,?,?,?,?::jsonb,1,'EXPLICIT')", UUID.randomUUID(), farm, plan,
                Timestamp.from(Instant.parse("2026-10-15T11:00:00Z")), Timestamp.from(Instant.parse("2026-10-15T12:00:01Z")),
                "{\"schemaVersion\":1,\"capabilities\":[\"AI_AGENT\"],\"limits\":{\"activeCattle\":100,\"workerSeats\":10}}");
        assertThat(admitAfterUserLockWait(request(owner, key()), "2026-10-15T12:00:02Z"))
                .isEqualTo("AI_USAGE_LIMIT_EXCEEDED");
        assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void knownKeyStillReturnsOriginalPendingAcrossMonthAndAuthorizationWait() throws Exception {
        clock.set("2026-10-31T23:59:59Z");
        AiRequest request = request(owner, key());
        var first = (Accepted) usage.admit(request);
        Object result = admitAfterUserLockWait(request, "2026-11-01T00:00:01Z");
        assertThat(result).isInstanceOfSatisfying(Pending.class, pending -> {
            assertThat(pending.operationId()).isEqualTo(first.handle().operationId());
            assertThat(pending.deadline()).isEqualTo(first.handle().deadline());
        });
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_usage_buckets WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
    }

    @Test void newReservationDeadlineStartsAfterTheAuthorizationWait() throws Exception {
        Object result = admitAfterUserLockWait(request(owner, key()), "2026-10-15T12:02:00Z");
        assertThat(result).isInstanceOfSatisfying(Accepted.class, accepted -> {
            assertThat(accepted.handle().deadline()).isEqualTo(Instant.parse("2026-10-15T12:17:00Z"));
            assertThat(jdbc.queryForObject("SELECT created_at FROM farm_ai_operations WHERE id=?", Timestamp.class,
                    accepted.handle().operationId()).toInstant()).isEqualTo(Instant.parse("2026-10-15T12:02:00Z"));
        });
    }

    private Object admitAfterUserLockWait(AiRequest request, String nextTime) throws Exception {
        try (var blocker = jdbc.getDataSource().getConnection(); var executor = Executors.newSingleThreadExecutor()) {
            blocker.setAutoCommit(false);
            int blockerPid;
            try (var statement = blocker.createStatement(); var pid = statement.executeQuery("SELECT pg_backend_pid()")) {
                assertThat(pid.next()).isTrue(); blockerPid = pid.getInt(1);
            }
            try (var statement = blocker.prepareStatement("SELECT id FROM users WHERE id=? FOR UPDATE")) {
                statement.setObject(1, owner);
                try (var locked = statement.executeQuery()) { assertThat(locked.next()).isTrue(); }
            }
            var admission = executor.submit(() -> {
                login(owner);
                try { return (Object) usage.admit(request); }
                catch (AppException failure) { return failure.getErrorCode().name(); }
                finally { SecurityContextHolder.clearContext(); }
            });
            try {
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                boolean blocked = false;
                do {
                    blocked = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "SELECT EXISTS(SELECT 1 FROM pg_stat_activity "
                            + "WHERE wait_event_type='Lock' AND ? = ANY(pg_blocking_pids(pid)))", Boolean.class, blockerPid));
                    if (blocked || admission.isDone()) break;
                } while (System.nanoTime() < end);
                assertThat(blocked).as("Admission reached the real authorization user-row lock").isTrue();
                clock.set(nextTime);
            } finally { blocker.rollback(); }
            return admission.get(20, TimeUnit.SECONDS);
        }
    }
}
