package com.smartcattle.core_service.integration.agent;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourceRepository;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationNotFoundException;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.dialogue.AgentMessagePersistence;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.domain.operations.expense.ExpenseRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.FarmOwnerLookup;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Real committed SQL fixtures: a test-wide transaction would hide the admission inputs. */
class AiMeteredAgentPersistenceIntegrationTest extends AiUsageTestDatabase {
    private AgentConversationRepository conversations;
    private FixturePersistence persistence;
    private static final AgentTurn TURN = new AgentTurn(ReplyKind.ADVICE, null,
            "Safe server reply", null, List.of());

    @BeforeEach void persistenceBoundary() {
        conversations = new AgentConversationRepository(jdbc, new ObjectMapper().findAndRegisterModules());
        persistence = new FixturePersistence(usage, conversations, new AgentAdviceSourcePolicy(new AgentAdviceSourceRepository(jdbc, new ExpenseRepository(jdbc))));
    }

    @Test void resultAndUsageCommitTogetherAndRetryReturnsTheSameMessage() {
        String key = key();
        var request = request(owner, key);
        var handle = ((Accepted) usage.admit(request)).handle();
        assertThat(usage.dispatch(handle)).isTrue();
        var result = persistence.complete(handle, conversation, "test input", TURN);
        assertThat(result.kind()).isEqualTo(ReplyKind.ADVICE);
        assertThat(result.content()).isEqualTo("Safe server reply");
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        assertThat(state(handle)).isEqualTo("SUCCEEDED");
        var replay = (Replay) usage.admit(request);
        assertThat(persistence.replay(farm, owner, conversation, replay.result())).isEqualTo(result);
        assertThat(messageCount()).isEqualTo(2);
    }

    @Test void replaySurvivesDowngradeAndChangedHistoryOutsideTheLastTwentyMessages() {
        var request = request(owner, key());
        var handle = ((Accepted) usage.admit(request)).handle();
        usage.dispatch(handle);
        var result = persistence.complete(handle, conversation, "test input", TURN);
        for (int i = 0; i < 12; i++) {
            conversations.saveExchange(farm, owner, conversation, "Later user message", TURN);
        }
        EntitlementTestFixtures.setFreeAccountPolicy(jdbc, owner, """
                {"schemaVersion":3,"capabilities":[],
                 "limits":{"activeCattle":100,"workerSeats":5,"aiAgentMonthly":0,"aiVisionMonthly":0}}
                """);
        assertThatThrownBy(() -> usage.admit(request(owner, key())))
                .isInstanceOfSatisfying(AppException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_INCLUDED));
        assertThat(conversations.get(farm, owner, conversation).messages())
                .noneMatch(message -> message.id().equals(result.id()));
        var replay = (Replay) usage.admit(request);
        assertThat(persistence.replay(farm, owner, conversation, replay.result())).isEqualTo(result);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(messageCount()).isEqualTo(26);
    }

    @Test void replayDoesNotExposeAnotherActorFarmOrConversation() {
        var handle = dispatched();
        var message = persistence.complete(handle, conversation, "test input", TURN);
        var reference = new AiResultRef(AiOperationKind.AGENT_MESSAGE, message.id(), null, null, null);
        assertThatThrownBy(() -> persistence.replay(farm, worker, conversation, reference))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> persistence.replay(UUID.randomUUID(), owner, conversation, reference)).isInstanceOf(AgentConversationNotFoundException.class);
        assertThatThrownBy(() -> persistence.replay(farm, owner, conversation(farm, owner), reference)).isInstanceOf(AgentConversationNotFoundException.class);
    }

    @Test void failureAndDraftReferencesCannotBeReplayedAsSuccessfulMessages() {
        var failed = conversations.saveExchange(farm, owner, conversation, "Failed input",
                new AgentTurn(ReplyKind.FAILURE, null, "Safe unavailable reply", null, List.of()));
        assertThatThrownBy(() -> persistence.replay(farm, owner, conversation,
                new AiResultRef(AiOperationKind.AGENT_MESSAGE, failed.id(), null, null, null)))
                .isInstanceOf(AgentConversationNotFoundException.class);
        assertThatThrownBy(() -> persistence.replay(farm, owner, conversation,
                new AiResultRef(AiOperationKind.AGENT_DRAFT, failed.id(), "UNSUPPORTED", "Safe reply", null)))
                .isInstanceOf(AppException.class);
    }

    @Test void revokedActorCannotCompleteOrReplay() {
        var handle = dispatched();
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, owner);
        assertThatThrownBy(() -> persistence.complete(handle, conversation, "test input", TURN))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(messageCount()).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE farm_id=? AND user_id=?", farm, owner);
        var result = persistence.complete(handle, conversation, "test input", TURN);
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", owner);
        assertThatThrownBy(() -> persistence.replay(farm, owner, conversation,
                new AiResultRef(AiOperationKind.AGENT_MESSAGE, result.id(), null, null, null)))
                .isInstanceOf(AgentConversationNotFoundException.class);
    }

    @Test void wrongConversationRollsBackTheExchangeAndCounters() {
        var handle = dispatched();
        UUID other = conversation(farm, owner);
        assertThatThrownBy(() -> persistence.complete(handle, other, "test input", TURN)).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(state(handle)).isEqualTo("DISPATCHED");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void counterWriteFailureRollsBackBothMessagesAndOperationResult() {
        var handle = dispatched();
        jdbc.execute("CREATE FUNCTION reject_agent_usage() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.used > OLD.used THEN RAISE EXCEPTION 'Synthetic usage failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER reject_agent_usage BEFORE UPDATE ON farm_ai_usage_buckets FOR EACH ROW EXECUTE FUNCTION reject_agent_usage()");
        try {
            assertThatThrownBy(() -> persistence.complete(handle, conversation, "test input", TURN))
                    .isInstanceOfSatisfying(AppException.class, failure -> {
                        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
                        assertThat(failure.getCause()).isNull();
                    });
            assertThat(messageCount()).isZero();
            assertThat(state(handle)).isEqualTo("DISPATCHED");
            assertThat(counter("used")).isZero();
            assertThat(counter("reserved")).isEqualTo(1);
        } finally {
            jdbc.execute("DROP TRIGGER reject_agent_usage ON farm_ai_usage_buckets");
            jdbc.execute("DROP FUNCTION reject_agent_usage()");
        }
    }

    @Test void expiredCompletionAndDuplicateCompletionNeverAppendMessages() {
        var handle = dispatched();
        persistence.complete(handle, conversation, "test input", TURN);
        assertThatThrownBy(() -> persistence.complete(handle, conversation, "test input", TURN)).isInstanceOf(AppException.class);
        assertThat(messageCount()).isEqualTo(2);
        policy(2, 1);
        var expired = dispatched();
        clock.set("2026-10-15T12:15:00Z");
        assertThatThrownBy(() -> persistence.complete(expired, conversation, "test input", TURN))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.AI_REQUEST_EXPIRED));
        assertThat(messageCount()).isEqualTo(2);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void concurrentCompletionHasOneExchangeAndOneUsedUnit() throws Exception {
        var handle = dispatched();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(executor.submit(() -> finish(handle, start)), executor.submit(() -> finish(handle, start)));
            start.countDown();
            var results = List.of(tasks.get(0).get(10, TimeUnit.SECONDS), tasks.get(1).get(10, TimeUnit.SECONDS));
            assertThat(results).containsExactlyInAnyOrder("SUCCESS", "CONFLICT");
        }
        assertThat(messageCount()).isEqualTo(2);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
    }

    @Test void lostCommitAcknowledgementStillReplaysOneDurableExchange() {
        var transactions = new LostAcknowledgement(new DataSourceTransactionManager(jdbc.getDataSource()));
        var codec = new EntitlementPolicyCodec();
        usage = new AiUsageService(new AiUsageRepository(jdbc, codec),
                new AiQuotaResolver(new EntitlementResolver(jdbc, new FarmOwnerLookup(jdbc), new OwnerPlanTermRepository(jdbc, codec))),
                new SubscriptionPolicyProperties(EnforcementMode.ENFORCE),
                new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10),
                clock, metrics, transactions, membershipSessions());
        persistence = new FixturePersistence(usage, conversations, new AgentAdviceSourcePolicy(new AgentAdviceSourceRepository(jdbc, new ExpenseRepository(jdbc))));
        var request = request(owner, key());
        var handle = ((Accepted) usage.admit(request)).handle();
        usage.dispatch(handle);
        transactions.loseNext.set(true);
        assertThatThrownBy(() -> persistence.complete(handle, conversation, "test input", TURN))
                .isInstanceOfSatisfying(AppException.class, failure -> {
                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
                    assertThat(failure.getCause()).isNull();
                });
        var replay = (Replay) usage.admit(request);
        var message = persistence.replay(farm, owner, conversation, replay.result());
        assertThat(message.content()).isEqualTo("Safe server reply");
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        assertThat(messageCount()).isEqualTo(2);
        assertThatThrownBy(() -> persistence.complete(handle, conversation, "test input", TURN)).isInstanceOf(AppException.class);
        assertThat(messageCount()).isEqualTo(2);
    }

    @Test void directReplayCannotImpersonateTheSavedActor() {
        var handle = dispatched();
        var message = persistence.complete(handle, conversation, "test input", TURN);
        login(worker);
        assertThatThrownBy(() -> persistence.replay(farm, owner, conversation,
                new AiResultRef(AiOperationKind.AGENT_MESSAGE, message.id(), null, null, null)))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> persistence.replay(farm, owner, conversation,
                new AiResultRef(AiOperationKind.AGENT_MESSAGE, message.id(), null, null, null)))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test void failureReplyCannotCommitAsAChargedSuccessfulResult() {
        var handle = dispatched();
        assertThatThrownBy(() -> persistence.complete(handle, conversation, "test input",
                new AgentTurn(ReplyKind.FAILURE, null, "Safe unavailable reply", null, List.of())))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(messageCount()).isZero();
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(state(handle)).isEqualTo("DISPATCHED");
    }

    /** Isolate exchange/quota atomicity here; real invocation locks/revocation are HTTP-tested in AgentSelfCompletionFenceIntegrationTest. */
    private static final class FixturePersistence extends AgentMessagePersistence {
        FixturePersistence(AiUsageService usage, AgentConversationRepository conversations, AgentAdviceSourcePolicy sources) {
            super(usage, conversations, sources, mock(AiInvocationCoordinator.class));
        }
        Message complete(AiAdmissionHandle handle, UUID conversation, String prompt, AgentTurn turn) {
            var invocation = new AiInvocationContext(handle.farmId(), handle.actorId(), 0, FarmRole.FARM_OWNER, Mode.PLATFORM, 0, false, Map.of());
            return super.complete(handle, conversation, prompt, turn, invocation);
        }
    }

    private static final class LostAcknowledgement implements PlatformTransactionManager {
        private final PlatformTransactionManager delegate;
        private final AtomicBoolean loseNext = new AtomicBoolean();

        private LostAcknowledgement(PlatformTransactionManager delegate) { this.delegate = delegate; }
        @Override public TransactionStatus getTransaction(TransactionDefinition definition) { return delegate.getTransaction(definition); }
        @Override public void commit(TransactionStatus status) {
            delegate.commit(status);
            if (loseNext.compareAndSet(true, false)) throw new TransactionSystemException("Synthetic lost commit acknowledgement");
        }
        @Override public void rollback(TransactionStatus status) { delegate.rollback(status); }
    }

    private String finish(AiAdmissionHandle handle, CountDownLatch start) throws InterruptedException {
        start.await(); login(owner);
        try { persistence.complete(handle, conversation, "test input", TURN); return "SUCCESS"; }
        catch (AppException failure) { return failure.getErrorCode().name(); }
        finally { SecurityContextHolder.clearContext(); }
    }

    private AiAdmissionHandle dispatched() {
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle();
        assertThat(usage.dispatch(handle)).isTrue();
        return handle;
    }

    private long messageCount() {
        return jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Long.class, conversation);
    }
}
