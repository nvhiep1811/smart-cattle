package com.smartcattle.core_service.integration.email;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Compatibility name: delivery is post-commit, but its durable intent is not.
 * Persist through the existing transactional outbox so a failed insert aborts the
 * business change rather than silently losing its security notice. No transport is invoked here.
 */
@Component
@RequiredArgsConstructor
public class EmailPostCommitPublisher {
    private final EmailOutboxService outbox;

    public void publish(String idempotencyKey, EmailTemplateRequest request) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Email notice requires an active transaction");
        }
        outbox.enqueue(idempotencyKey, request);
    }
}
