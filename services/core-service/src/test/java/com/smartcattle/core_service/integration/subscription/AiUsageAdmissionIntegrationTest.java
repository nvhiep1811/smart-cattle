package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Pending;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Terminal;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiUsageAdmissionIntegrationTest extends AiUsageTestDatabase {
    @ParameterizedTest
    @ValueSource(strings = {"2026-10-15T12:00:00.123456789Z", "2026-10-15T12:00:00.123456123Z"})
    void persistedTimestampPrecisionDoesNotInvalidateAdmissionFence(String instant) {
        clock.set(instant);
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle();
        assertThat(usage.dispatch(handle)).isTrue();
        assertThat(usage.complete(handle, () -> new AiCompletion<>("response", writeAssistant(handle, conversation))))
                .isEqualTo("response");
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
    }

    @Test void lastUnitSharedAcrossOwnerAndWorker() {
        var accepted = (Accepted) usage.admit(request(owner, key()));
        login(worker);
        assertThatThrownBy(() -> usage.admit(request(worker, key())))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode().name()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED"));
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(state(accepted.handle())).isEqualTo("RESERVED");
    }

    @Test void retryConflictIncludesKindAndTarget() {
        String key = key(); usage.admit(request(owner, key));
        for (var changed : new Object[][]{{AiOperationKind.AGENT_DRAFT, conversation, "test input"},
                {AiOperationKind.AGENT_MESSAGE, UUID.randomUUID(), "test input"},
                {AiOperationKind.AGENT_MESSAGE, conversation, "changed input"}}) {
            var request = request(farm, owner, (AiOperationKind) changed[0], (UUID) changed[1], key, (String) changed[2]);
            assertThatThrownBy(() -> usage.admit(request)).isInstanceOfSatisfying(AppException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        }
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void memberChangesNeverMintQuota() {
        usage.admit(request(owner, key()));
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, worker);
        login(worker);
        assertThatThrownBy(() -> usage.admit(request(worker, key()))).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE farm_id=? AND user_id=?", farm, worker);
        assertThatThrownBy(() -> usage.admit(request(worker, key()))).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode().name()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED"));
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void actorAcrossFarmsUsesSelectedPool() {
        UUID second = UUID.randomUUID(); jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Second pool')", second);
        addMember(second, owner, "FIELD_WORKER");
        usage.admit(request(owner, key()));
        assertThat(usage.admit(request(second, owner, AiOperationKind.AGENT_MESSAGE, conversation(second, owner), key(), "test")))
                .isInstanceOf(Accepted.class);
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void separateVisionPoolDoesNotMultiplyAgentPool() {
        usage.admit(request(owner, key()));
        assertThat(usage.admit(request(farm, owner, AiOperationKind.VISION_PREVIEW, UUID.randomUUID(), key(), "test")))
                .isInstanceOf(Accepted.class);
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void unknownPastOrFutureMonthRejected() {
        for (String month : new String[]{"2026-09", "2026-11"}) {
            assertThatThrownBy(() -> usage.admit(request(owner, month + ":" + UUID.randomUUID())))
                    .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        }
        assertThat(counter("reserved")).isZero();
    }

    @Test void knownOldKeyReplaysOriginalMonthBeforeCurrentPolicyLookup() {
        clock.set("2026-10-31T23:58:00Z");
        String key = key(); var request = request(owner, key);
        var handle = ((Accepted) usage.admit(request)).handle();
        assertThat(usage.dispatch(handle)).isTrue();
        clock.set("2026-11-01T00:01:00Z");
        var result = usage.complete(handle, () -> new AiCompletion<>("response", writeAssistant(handle, conversation)));
        assertThat(result).isEqualTo("response");
        jdbc.update("UPDATE service_plans SET entitlement_policy=NULL,entitlement_policy_revision=0 WHERE is_default");
        assertThat(usage.admit(request)).isInstanceOf(Replay.class);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT period_start FROM farm_ai_operations WHERE id=?", Instant.class, handle.operationId()))
                .isEqualTo(Instant.parse("2026-10-01T00:00:00Z"));
    }

    @Test void dispatchAndCompletionAreFencedAndBusinessResultIsAtomic() {
        var request = request(owner, key()); var handle = ((Accepted) usage.admit(request)).handle();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertThat(usage.dispatch(handle)).isTrue();
        assertThat(usage.dispatch(handle)).isFalse();
        assertThat(usage.complete(handle, () -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return new AiCompletion<>("usable", writeAssistant(handle, conversation));
        })).isEqualTo("usable");
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
        assertThat(usage.admit(request)).isInstanceOf(Replay.class);
        assertThatThrownBy(() -> usage.complete(handle, () -> { throw new AssertionError("Writer must not run again"); }))
                .isInstanceOf(AppException.class);
    }

    @Test void failedWriterRollsBackResultAndCountersWithoutPermitToRedispatch() {
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle(); usage.dispatch(handle);
        assertThatThrownBy(() -> usage.complete(handle, () -> {
            writeAssistant(handle, conversation); throw new AppException(ErrorCode.CONFLICT);
        })).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(counter("reserved")).isEqualTo(1); assertThat(counter("used")).isZero();
        assertThat(usage.dispatch(handle)).isFalse();
    }

    @Test void unknownOutcomeRetainsReservationAndNeverRedispatches() {
        String key = key(); var handle = ((Accepted) usage.admit(request(owner, key))).handle();
        usage.dispatch(handle); usage.fail(handle, AiFailureEvidence.UNKNOWN, ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(state(handle)).isEqualTo("UNCERTAIN");
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(usage.dispatch(handle)).isFalse();
        assertThat(usage.admit(request(owner, key))).isInstanceOf(Pending.class);
        assertThat(usage.complete(handle, () -> new AiCompletion<>("result", writeAssistant(handle, conversation))))
                .isEqualTo("result");
        usage.fail(handle, AiFailureEvidence.COMPLETE_NO_RESULT, ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
    }

    @ParameterizedTest @ValueSource(strings = {"NO_DISPATCH", "COMPLETE_NO_RESULT"})
    void definitiveFailureReleasesExactlyOnceAndReplaysTerminal(String evidence) {
        String key = key(); var handle = ((Accepted) usage.admit(request(owner, key))).handle();
        usage.dispatch(handle);
        usage.fail(handle, AiFailureEvidence.valueOf(evidence), ErrorCode.SERVICE_UNAVAILABLE);
        usage.fail(handle, AiFailureEvidence.valueOf(evidence), ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(counter("reserved")).isZero(); assertThat(counter("used")).isZero();
        assertThat(usage.admit(request(owner, key))).isEqualTo(new Terminal("SERVICE_UNAVAILABLE"));
        assertThat(usage.dispatch(handle)).isFalse();
    }

    @Test void midMonthChangesAndLegacyUsageDoNotResetCountersOrRewriteAdmittedPolicy() {
        String v1 = "{\"schemaVersion\":1,\"capabilities\":[\"AI_AGENT\"],\"limits\":{\"activeCattle\":100,\"workerSeats\":5}}";
        UUID subscription = UUID.randomUUID();
        UUID paid = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,is_default) VALUES (?,?,'Old paid',120000,false)", paid, "OLD_" + paid);
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at) VALUES (?,?,?,'ACTIVE','2026-10-01Z','2026-10-16Z')",
                subscription, farm, paid);
        jdbc.update("INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,effective_at,expires_at,policy_snapshot,policy_revision,policy_origin) VALUES (?,?,?,?,'2026-10-01Z','2026-10-16Z',?::jsonb,1,'EXPLICIT')",
                UUID.randomUUID(), farm, paid, subscription, v1);
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle(); usage.dispatch(handle);
        assertThat(jdbc.queryForObject("SELECT policy_state FROM farm_ai_operations WHERE id=?", String.class, handle.operationId()))
                .isEqualTo("LEGACY_UNMETERED");
        usage.complete(handle, () -> new AiCompletion<>("reply", writeAssistant(handle, conversation)));
        clock.set("2026-10-17T00:00:00Z");
        assertThatThrownBy(() -> usage.admit(request(owner, key()))).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode().name()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED"));
        policy(2, 1);
        var next = ((Accepted) usage.admit(request(owner, key()))).handle();
        policy(0, 0);
        assertThat(usage.dispatch(next)).isTrue();
        usage.complete(next, () -> new AiCompletion<>("next", writeAssistant(next, conversation)));
        assertThat(counter("used")).isEqualTo(2);
    }

    @ParameterizedTest @ValueSource(strings = {"OFF", "OBSERVE"})
    void nonEnforcingModesStillReserveAndFenceZeroQuota(String mode) {
        policy(0, 0); usage = service(EnforcementMode.valueOf(mode));
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle();
        assertThat(usage.dispatch(handle)).isTrue(); assertThat(usage.dispatch(handle)).isFalse();
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void quotaZeroAndMissingPolicyAreNotUnlimitedUnderEnforce() {
        policy(0, 0);
        assertThatThrownBy(() -> usage.admit(request(owner, key()))).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode().name()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED"));
        jdbc.update("UPDATE service_plans SET entitlement_policy=NULL,entitlement_policy_revision=0 WHERE is_default");
        assertThatThrownBy(() -> usage.admit(request(owner, key()))).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE));
        assertThat(counter("reserved")).isZero();
        assertThat(service(EnforcementMode.OFF).admit(request(owner, key()))).isInstanceOf(Accepted.class);
    }

    @Test void revokedActorCannotCompleteReplayOrForgeAnotherActor() {
        String key = key(); var handle = ((Accepted) usage.admit(request(owner, key))).handle(); usage.dispatch(handle);
        login(worker);
        assertThatThrownBy(() -> usage.admit(request(owner, key))).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> usage.complete(handle, () -> { throw new AssertionError("Unauthorized writer"); }))
                .isInstanceOf(AppException.class);
        login(owner); jdbc.update("UPDATE users SET enabled=false WHERE id=?", owner);
        assertThatThrownBy(() -> usage.complete(handle, () -> { throw new AssertionError("Revoked writer"); }))
                .isInstanceOf(AppException.class);
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void deadlineFencesLateWriterWithoutExtendingOnRetry() {
        String key = key(); var handle = ((Accepted) usage.admit(request(owner, key))).handle(); usage.dispatch(handle);
        clock.set("2026-10-15T12:15:00Z");
        assertThatThrownBy(() -> usage.complete(handle, () -> { throw new AssertionError("Late writer"); }))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode().name()).isEqualTo("AI_REQUEST_EXPIRED"));
        assertThat(((Pending) usage.admit(request(owner, key))).deadline()).isEqualTo(Instant.parse("2026-10-15T12:15:00Z"));
        assertThat(counter("reserved")).isEqualTo(1); // Recovery, not a client retry, resolves expiry.
    }

    @Test void wrongTenantResultReferenceRollsBackTheBusinessWrite() {
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle(); usage.dispatch(handle);
        UUID outsider = newUser(); UUID otherConversation = conversation(farm, outsider);
        assertThatThrownBy(() -> usage.complete(handle, () -> new AiCompletion<>("unsafe", writeAssistant(handle, otherConversation))))
                .isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @ParameterizedTest @ValueSource(strings = {"bucket", "operation", "business", "result", "consume"})
    void failureAtEachSqlWriteCannotLeavePartialAccounting(String phase) {
        String table = phase.equals("bucket") || phase.equals("consume") ? "farm_ai_usage_buckets"
                : phase.equals("business") ? "agent_messages" : "farm_ai_operations";
        if (phase.equals("result") || phase.equals("consume") || phase.equals("business")) {
            var handle = ((Accepted) usage.admit(request(owner, key()))).handle(); usage.dispatch(handle);
            installFailure(table, "UPDATE", phase);
            if (phase.equals("business")) { jdbc.execute("DROP TRIGGER fail_write ON " + table); installFailure(table, "INSERT", phase); }
            try {
                assertThatThrownBy(() -> usage.complete(handle, () -> new AiCompletion<>("result", writeAssistant(handle, conversation))))
                        .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
                assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isZero();
            } finally { jdbc.execute("DROP TRIGGER fail_write ON " + table); }
        } else {
            installFailure(table, "INSERT OR UPDATE", phase);
            try {
                assertThatThrownBy(() -> usage.admit(request(owner, key()))).isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
                assertThat(counter("reserved")).isZero();
                assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE farm_id=?", Long.class, farm)).isZero();
            } finally { jdbc.execute("DROP TRIGGER fail_write ON " + table); }
        }
    }

    private void installFailure(String table, String action, String phase) {
        // Trigger text and identifiers are fixed test literals, never external input.
        jdbc.execute("CREATE OR REPLACE FUNCTION fail_ai_write() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic write failure'; END $$");
        jdbc.execute("CREATE TRIGGER fail_write BEFORE " + action + " ON " + table + " FOR EACH ROW EXECUTE FUNCTION fail_ai_write()");
    }

    @Test void databaseRejectsInvalidCountersPeriodsAndOperationBindings() {
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle();
        assertThatThrownBy(() -> jdbc.update("UPDATE farm_ai_usage_buckets SET reserved=-1 WHERE farm_id=?", farm))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE farm_ai_usage_buckets SET period_end=period_end+interval '1 day' WHERE farm_id=?", farm))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE farm_ai_operations SET state='SUCCEEDED' WHERE id=?", handle.operationId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE farm_ai_operations SET meter='VISION' WHERE id=?", handle.operationId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
