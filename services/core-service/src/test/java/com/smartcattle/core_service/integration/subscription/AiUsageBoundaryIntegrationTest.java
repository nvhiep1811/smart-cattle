package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.sql.Timestamp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.FarmOwnerLookup;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Pending;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiUsageBoundaryIntegrationTest extends AiUsageTestDatabase {
    @Test void membershipSessionRevocationPreventsAdmissionAndCompletionWithoutRevokingTheAccount() {
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle();
        usage.dispatch(handle);
        jdbc.update("UPDATE farm_memberships SET required_after_authentication_generation=0 WHERE farm_id=? AND user_id=?", farm, owner);
        assertThatThrownBy(() -> usage.complete(handle, () -> new AiCompletion<>("reply", writeAssistant(handle, conversation))))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> usage.admit(request(owner, key()))).isInstanceOf(AppException.class);
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT token_version FROM users WHERE id=?", Long.class, owner)).isZero();
    }
    @Test void uppercaseAndLowercaseUuidRetryReserveOnlyOneUnit() {
        String key = key(); usage.admit(request(owner, key));
        assertThat(usage.admit(request(owner, key.toUpperCase(Locale.ROOT)))).isInstanceOf(Pending.class);
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void countersAboveLimitNeverOverflowIntoAnotherAdmission() {
        policy(Long.MAX_VALUE, 0);
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle();
        jdbc.update("UPDATE farm_ai_usage_buckets SET used=?,reserved=? WHERE farm_id=? AND meter='AGENT'",
                Long.MAX_VALUE - 1, Long.MAX_VALUE, farm);
        assertThatThrownBy(() -> usage.admit(request(owner, key()))).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));
        assertThat(state(handle)).isEqualTo("RESERVED");
    }

    @ParameterizedTest @ValueSource(strings = {"OFF", "OBSERVE", "ENFORCE"})
    void unavailableLedgerFailsClosedBeforeDispatchInEveryMode(String mode) {
        usage = service(EnforcementMode.valueOf(mode));
        jdbc.execute("ALTER TABLE farm_ai_operations RENAME TO owned_unavailable_ai_operations");
        try {
            assertThatThrownBy(() -> usage.admit(request(owner, key()))).isInstanceOfSatisfying(AppException.class,
                    e -> { assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE); assertThat(e.getCause()).isNull(); });
            assertThat(counter("reserved")).isZero();
        } finally { jdbc.execute("ALTER TABLE owned_unavailable_ai_operations RENAME TO farm_ai_operations"); }
    }

    @Test void disabledCapabilityRemainsDistinctFromZeroMonthlyAllowance() {
        String withoutAgent = "{\"schemaVersion\":2,\"capabilities\":[\"AI_VISION\"],\"limits\":{\"activeCattle\":100,"
                + "\"workerSeats\":5,\"aiAgentMonthly\":0,\"aiVisionMonthly\":1}}";
        EntitlementTestFixtures.setFreeAccountPolicy(jdbc, owner, withoutAgent);
        assertThatThrownBy(() -> usage.admit(request(owner, key()))).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_INCLUDED));
        assertThat(counter("reserved")).isZero();
    }

    @Test void nullableOrUnboundedDraftMetadataCannotProduceAChargedOutcome() {
        var handle = ((Accepted) usage.admit(request(farm, owner, AiOperationKind.AGENT_DRAFT, conversation, key(), "test"))).handle();
        usage.dispatch(handle);
        for (String kind : new String[]{null, "OTHER", "CLARIFICATION"}) {
            assertThatThrownBy(() -> usage.complete(handle, () -> {
                var message = writeAssistant(handle, conversation);
                return new AiCompletion<>("reply", new AiResultRef(AiOperationKind.AGENT_DRAFT, message.resourceId(), kind,
                        "a".repeat(2001), null));
            })).isInstanceOf(AppException.class);
        }
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void writerCrossingDeadlineRollsBackItsResult() {
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle(); usage.dispatch(handle);
        assertThatThrownBy(() -> usage.complete(handle, () -> {
            var ref = writeAssistant(handle, conversation); clock.set("2026-10-15T12:15:00Z");
            return new AiCompletion<>("late", ref);
        })).isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_REQUEST_EXPIRED));
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void dispatchCommitAcknowledgementLossNeverGrantsRedispatch() {
        var commits = installAmbiguousCommits();
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle(); commits.loseNextAck.set(true);
        assertThatThrownBy(() -> usage.dispatch(handle)).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        assertThat(state(handle)).isEqualTo("DISPATCHED");
        assertThat(usage.dispatch(handle)).isFalse(); assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void resultCommitAcknowledgementLossReplaysDurableResultWithoutDoubleCharge() {
        var commits = installAmbiguousCommits();
        var request = request(owner, key()); var handle = ((Accepted) usage.admit(request)).handle(); usage.dispatch(handle);
        commits.loseNextAck.set(true);
        assertThatThrownBy(() -> usage.complete(handle, () -> new AiCompletion<>("reply", writeAssistant(handle, conversation))))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        assertThat(usage.admit(request)).isInstanceOf(Replay.class);
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
    }

    @Test void failedAdmissionAcknowledgementCannotBeRetriedAsANewDispatch() {
        var commits = installAmbiguousCommits(); var request = request(owner, key()); commits.loseNextAck.set(true);
        assertThatThrownBy(() -> usage.admit(request)).isInstanceOf(AppException.class);
        assertThat(usage.admit(request)).isInstanceOf(Pending.class);
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void providerEvidenceCannotCarrySensitiveCauseOrRawBody() {
        var failure = new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.UNKNOWN);
        assertThat(failure.getMessage()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE.getDefaultMessage());
        assertThat(failure.getCause()).isNull(); assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN);
    }

    @Test void safeNoProposalDraftUsesExistingUntypedExchangeWithoutLosingAUnit() {
        var handle = ((Accepted) usage.admit(request(farm, owner, AiOperationKind.AGENT_DRAFT, conversation, key(), "test"))).handle();
        usage.dispatch(handle);
        assertThat(usage.complete(handle, () -> {
            var ref = writeAssistant(handle, conversation);
            // Existing saveDraftExchange writes no reply_kind, but the persisted decision is safe and typed.
            jdbc.update("UPDATE agent_messages SET reply_kind=NULL WHERE id=?", ref.resourceId());
            return new AiCompletion<>("clarification", new AiResultRef(AiOperationKind.AGENT_DRAFT,
                    ref.resourceId(), "CLARIFICATION", "Please specify the animal", null));
        })).isEqualTo("clarification");
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
    }

    @Test void unavailableCommercialPolicyIsObservedOnlyOncePerAdmission() {
        usage = service(EnforcementMode.OBSERVE);
        jdbc.update("UPDATE owner_plan_terms SET converted_at=? WHERE owner_user_id=?",
                Timestamp.from(clock.instant()), owner);
        jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE is_default");
        try {
            assertThat(usage.admit(request(owner, key()))).isInstanceOf(Accepted.class);
            assertThat(metrics.get("smartcattle.ai.usage.would_deny")
                    .tags("reason", "SUBSCRIPTION_POLICY_UNAVAILABLE", "meter", "AGENT").counter().count()).isEqualTo(1);
        } finally { jdbc.update("UPDATE service_plans SET status='ACTIVE' WHERE is_default"); }
    }

    private AmbiguousCommitManager installAmbiguousCommits() {
        var commits = new AmbiguousCommitManager(new DataSourceTransactionManager(jdbc.getDataSource()));
        var codec = new EntitlementPolicyCodec();
        usage = new AiUsageService(new AiUsageRepository(jdbc, codec),
                new AiQuotaResolver(new EntitlementResolver(jdbc, new FarmOwnerLookup(jdbc), new OwnerPlanTermRepository(jdbc, codec))), new SubscriptionPolicyProperties(EnforcementMode.ENFORCE),
                new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10), clock, metrics, commits, membershipSessions());
        return commits;
    }

    /** Test double loses only the acknowledgement, never SQL writes or the actual transaction. */
    private static final class AmbiguousCommitManager implements PlatformTransactionManager {
        private final PlatformTransactionManager delegate;
        private final AtomicBoolean loseNextAck = new AtomicBoolean();
        private AmbiguousCommitManager(PlatformTransactionManager delegate) { this.delegate = delegate; }
        @Override public TransactionStatus getTransaction(TransactionDefinition definition) { return delegate.getTransaction(definition); }
        @Override public void commit(TransactionStatus status) {
            delegate.commit(status);
            if (loseNextAck.compareAndSet(true, false)) throw new TransactionSystemException("Synthetic lost commit acknowledgement");
        }
        @Override public void rollback(TransactionStatus status) { delegate.rollback(status); }
    }
}
