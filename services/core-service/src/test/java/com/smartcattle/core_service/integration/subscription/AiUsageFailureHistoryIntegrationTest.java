package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiUsageFailureHistoryIntegrationTest extends AiUsageTestDatabase {
    @Test void definitiveFailureStoresOneSafeExchangeWithoutChargingSuccessfulUsage() {
        var handle = dispatched();
        assertThat(failWithHistory(handle, AiFailureEvidence.COMPLETE_NO_RESULT)).isTrue();
        assertThat(failWithHistory(handle, AiFailureEvidence.COMPLETE_NO_RESULT)).isFalse();
        assertThat(state(handle)).isEqualTo("FAILED");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        assertThat(messageCount()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT reply_kind FROM agent_messages WHERE conversation_id=? AND role='ASSISTANT'",
                String.class, conversation)).isEqualTo("FAILURE");
    }

    @Test void unknownOutcomeStoresHistoryOnceAndKeepsItsReservation() {
        var handle = dispatched();
        assertThat(failWithHistory(handle, AiFailureEvidence.UNKNOWN)).isTrue();
        assertThat(failWithHistory(handle, AiFailureEvidence.UNKNOWN)).isFalse();
        assertThat(state(handle)).isEqualTo("UNCERTAIN");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(messageCount()).isEqualTo(2);
    }

    @Test void expiredOperationDoesNotWriteHistoryButTrustedFailureCanStillRelease() {
        var handle = dispatched();
        clock.set("2026-10-15T12:15:00Z");
        assertThat(failWithHistory(handle, AiFailureEvidence.COMPLETE_NO_RESULT)).isFalse();
        assertThat(messageCount()).isZero();
        usage.fail(handle, AiFailureEvidence.COMPLETE_NO_RESULT, ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(counter("reserved")).isZero();
    }

    @Test void revokedActorCannotAppendHistoryButFailureReleaseStillWorks() {
        var handle = dispatched();
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, owner);
        assertThatThrownBy(() -> failWithHistory(handle, AiFailureEvidence.COMPLETE_NO_RESULT))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(messageCount()).isZero();
        usage.fail(handle, AiFailureEvidence.COMPLETE_NO_RESULT, ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(counter("reserved")).isZero();
    }

    @Test void writerCrossingDeadlineRollsBackHistoryAndFailureState() {
        var handle = dispatched();
        assertThatThrownBy(() -> usage.failWithHistory(handle, AiFailureEvidence.COMPLETE_NO_RESULT,
                ErrorCode.SERVICE_UNAVAILABLE, () -> {
                    history(); clock.set("2026-10-15T12:15:00Z");
                }))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.AI_REQUEST_EXPIRED));
        assertThat(messageCount()).isZero();
        assertThat(state(handle)).isEqualTo("DISPATCHED");
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(counter("used")).isZero();
    }

    @Test void undispatchedOperationCannotAppendFailureHistory() {
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle();
        assertThat(failWithHistory(handle, AiFailureEvidence.NO_DISPATCH)).isFalse();
        assertThat(messageCount()).isZero();
        assertThat(state(handle)).isEqualTo("RESERVED");
    }

    @Test void staleAttemptFenceCannotAppendHistoryOrReleaseSomeoneElsesAttempt() {
        var handle = dispatched();
        jdbc.update("UPDATE farm_ai_operations SET attempt_fence=? WHERE id=?", UUID.randomUUID(), handle.operationId());
        assertThatThrownBy(() -> failWithHistory(handle, AiFailureEvidence.COMPLETE_NO_RESULT))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(messageCount()).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(state(handle)).isEqualTo("DISPATCHED");
    }

    @Test void successfulOperationCannotBeReplacedWithFailureHistory() {
        var handle = dispatched();
        usage.complete(handle, () -> {
            var result = writeAssistant(handle, conversation);
            return new AiCompletion<>("Safe reply", result);
        });
        assertThat(failWithHistory(handle, AiFailureEvidence.COMPLETE_NO_RESULT)).isFalse();
        assertThat(messageCount()).isEqualTo(1);
        assertThat(state(handle)).isEqualTo("SUCCEEDED");
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
    }

    @Test void failureCounterWriteErrorRollsBackHistoryAndFailureTransition() {
        var handle = dispatched();
        jdbc.execute("CREATE FUNCTION reject_failure_release() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.reserved < OLD.reserved THEN RAISE EXCEPTION 'Synthetic release failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER reject_failure_release BEFORE UPDATE ON farm_ai_usage_buckets FOR EACH ROW EXECUTE FUNCTION reject_failure_release()");
        try {
            assertThatThrownBy(() -> failWithHistory(handle, AiFailureEvidence.COMPLETE_NO_RESULT))
                    .isInstanceOfSatisfying(AppException.class, failure -> {
                        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
                        assertThat(failure.getCause()).isNull();
                    });
            assertThat(messageCount()).isZero();
            assertThat(state(handle)).isEqualTo("DISPATCHED");
            assertThat(counter("used")).isZero();
            assertThat(counter("reserved")).isEqualTo(1);
        } finally {
            jdbc.execute("DROP TRIGGER reject_failure_release ON farm_ai_usage_buckets");
            jdbc.execute("DROP FUNCTION reject_failure_release()");
        }
    }

    private boolean failWithHistory(AiAdmissionHandle handle, AiFailureEvidence evidence) {
        return usage.failWithHistory(handle, evidence, ErrorCode.SERVICE_UNAVAILABLE, this::history);
    }

    private void history() {
        new AgentConversationRepository(jdbc, new ObjectMapper().findAndRegisterModules())
                .saveExchange(farm, owner, conversation, "test input",
                        new AgentTurn(ReplyKind.FAILURE, null, "Safe unavailable reply", null, List.of()));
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
