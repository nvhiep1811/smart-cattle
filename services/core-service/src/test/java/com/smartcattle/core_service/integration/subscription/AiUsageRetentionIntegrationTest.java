package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiResultEvidenceReader;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRecoveryService;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiUsageRetentionIntegrationTest extends AiUsageTestDatabase {
    private AiUsageRecoveryService recovery;
    @BeforeEach void retentionBoundary() {
        recovery = new AiUsageRecoveryService(new AiUsageRepository(jdbc, new EntitlementPolicyCodec()), new AiResultEvidenceReader(jdbc),
                new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10), clock, metrics, new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    @AfterEach void removeOwnedLedgerFixture() {
        jdbc.update("DELETE FROM farm_ai_operations WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farm_ai_usage_buckets WHERE farm_id=?", farm);
    }

    @Test void tombstoneRetainedForNinetyDaysBeyondPeriodEnd() {
        var handle = failed(); clock.set("2027-01-29T23:59:59Z");
        assertThat(recovery.purgeTombstones(clock.instant(), 100)).isZero(); assertThat(state(handle)).isEqualTo("FAILED");
        clock.set("2027-01-30T00:00:00Z"); assertThat(recovery.purgeTombstones(clock.instant(), 100)).isEqualTo(1);
        assertThat(operationCount(handle)).isZero(); assertThat(counter("reserved")).isZero();
    }

    @Test void purgedOldKeyStillCannotDispatch() {
        String key = key(); var request = request(owner, key); var handle = ((Accepted) usage.admit(request)).handle();
        usage.fail(handle, AiFailureEvidence.NO_DISPATCH, ErrorCode.SERVICE_UNAVAILABLE);
        clock.set("2027-02-01T00:00:00Z"); recovery.purgeTombstones(clock.instant(), 100);
        assertThatThrownBy(() -> usage.admit(request)).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(operationCount(handle)).isZero(); assertThat(counter("reserved")).isZero();
    }

    @Test void purgeNeverDeletesLiveWorkOrReferencedBusinessResults() {
        policy(4, 4); var live = accepted(); var successful = accepted(); usage.dispatch(successful);
        var result = usage.complete(successful, () -> { var ref = writeAssistant(successful, conversation); return new AiCompletion<>(ref, ref); });
        clock.set("2027-02-01T00:00:00Z"); assertThat(recovery.purgeTombstones(clock.instant(), 100)).isEqualTo(1);
        assertThat(state(live)).isEqualTo("RESERVED"); assertThat(counter("reserved")).isEqualTo(1); assertThat(counter("used")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE id=?", Long.class, result.resourceId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_usage_buckets WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
    }

    @Test void purgeIsBoundedAndCanContinueNextBatch() {
        policy(5, 5); failed(); failed(); failed(); clock.set("2027-02-01T00:00:00Z");
        assertThat(recovery.purgeTombstones(clock.instant(), 2)).isEqualTo(2);
        assertThat(recovery.purgeTombstones(clock.instant(), 2)).isEqualTo(1);
        assertThat(recovery.purgeTombstones(clock.instant(), 2)).isZero();
    }

    @Test void purgeRejectsInvalidBatchBounds() {
        assertThatThrownBy(() -> recovery.purgeTombstones(clock.instant(), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> recovery.purgeTombstones(clock.instant(), 101)).isInstanceOf(IllegalArgumentException.class);
    }

    private AiAdmissionHandle accepted() { return ((Accepted) usage.admit(request(owner, key()))).handle(); }
    private AiAdmissionHandle failed() { var handle = accepted(); usage.fail(handle, AiFailureEvidence.NO_DISPATCH, ErrorCode.SERVICE_UNAVAILABLE); return handle; }
    private long operationCount(AiAdmissionHandle handle) { return jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE id=?", Long.class, handle.operationId()); }
}
