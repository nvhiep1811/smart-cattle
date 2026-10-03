package com.smartcattle.core_service.integration.email;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Component
@RequiredArgsConstructor
public class EmailPostCommitPublisher {
    private final PlatformTransactionManager transactions;
    private final EmailOutboxService outbox;

    public void publish(String idempotencyKey, EmailTemplateRequest request) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Post-commit email requires an active transaction");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                TransactionTemplate next = new TransactionTemplate(transactions);
                next.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                try {
                    next.executeWithoutResult(status -> outbox.enqueue(idempotencyKey, request));
                } catch (RuntimeException ignored) {
                    log.warn("Post-commit email could not be queued; event={}", request.template());
                }
            }
        });
    }
}
