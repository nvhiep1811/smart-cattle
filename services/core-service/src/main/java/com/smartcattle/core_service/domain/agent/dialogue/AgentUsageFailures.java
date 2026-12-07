package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiAdmission;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Pending;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Terminal;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageException;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.AiTerminalReplayFailure;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Local accounting only; never retries a provider or logs user/provider content. */
@Component
@RequiredArgsConstructor
@Slf4j
class AgentUsageFailures {
    private final AiUsageService usage;

    static boolean isProviderUnavailable(ErrorCode code) {
        return code == ErrorCode.SERVICE_UNAVAILABLE
                || code == ErrorCode.AI_PROVIDER_RATE_LIMITED
                || code == ErrorCode.AI_PROVIDER_CIRCUIT_OPEN;
    }

    static AiAdmissionHandle accepted(AiAdmission admission) {
        if (admission instanceof Accepted accepted) return accepted.handle();
        if (admission instanceof Pending pending) throw new AiUsageException(pending.operationId(), pending.deadline());
        if (admission instanceof Terminal terminal) {
            ErrorCode code;
            try { code = ErrorCode.valueOf(terminal.errorCode()); }
            catch (IllegalArgumentException | NullPointerException invalid) { code = ErrorCode.SERVICE_UNAVAILABLE; }
            if (!code.getHttpStatus().isError()) code = ErrorCode.SERVICE_UNAVAILABLE;
            if (code.getHttpStatus().is5xxServerError()) {
                throw new AiTerminalReplayFailure(code);
            }
            throw new AppException(code);
        }
        throw new AppException(ErrorCode.CONFLICT);
    }

    RuntimeException settle(AiAdmissionHandle handle, RuntimeException error,
                            AiFailureEvidence fallbackEvidence, Runnable failureHistory) {
        AiFailureEvidence evidence = error instanceof AiProviderFailure provider
                ? provider.evidence() : fallbackEvidence;
        ErrorCode code = error instanceof AppException app ? app.getErrorCode()
                : error instanceof CattleNotFoundException || error instanceof OperationsNotFoundException
                ? ErrorCode.RESOURCE_NOT_FOUND
                : error instanceof AgentConversationNotFoundException ? ErrorCode.AGENT_CONVERSATION_NOT_FOUND
                : ErrorCode.INTERNAL_SERVER_ERROR;
        RuntimeException response = sanitizeResponse(error, code, evidence);
        if (failureHistory != null && isProviderUnavailable(code)) {
            try { usage.failWithHistory(handle, evidence, code, failureHistory); }
            catch (RuntimeException historyError) {
                if (historyError instanceof AgentConversationNotFoundException
                        || historyError instanceof AppException app
                        && (app.getErrorCode() == ErrorCode.FORBIDDEN || app.getErrorCode() == ErrorCode.UNAUTHORIZED)) {
                    response = historyError;
                } else log.warn("Could not persist fenced Agent failure history");
            }
        }
        try { usage.fail(handle, evidence, code); }
        catch (RuntimeException accountingError) {
            // A durable pending operation is safer than redispatch after a database outage/ack loss.
            log.warn("Could not reconcile Agent failure accounting");
        }
        return response;
    }

    private static RuntimeException sanitizeResponse(RuntimeException error, ErrorCode code, AiFailureEvidence evidence) {
        if (error instanceof AppException && isProviderUnavailable(code)) {
            Integer retryAfter = error instanceof AiProviderFailure provider ? provider.retryAfterSeconds() : null;
            return new AiProviderFailure(code, evidence, retryAfter);
        }
        return error;
    }
}
