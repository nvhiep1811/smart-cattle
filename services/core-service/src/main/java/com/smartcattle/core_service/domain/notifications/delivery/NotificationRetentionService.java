package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.config.properties.NotificationRetentionProperties;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationRetentionService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Bounded delivery-only redaction, independent of channel/provider availability. */
@Service
public class NotificationRetentionService {
    private final NotificationRetentionRepository repository;
    private final NotificationPushDeliveryRepository push;
    private final NotificationInstallationRetentionService installations;
    private final NotificationRetentionProperties properties;
    private final TransactionTemplate tx;
    private final Clock clock;
    public record Result(int events, int receipts, int installations) { }

    public NotificationRetentionService(NotificationRetentionRepository repository, NotificationPushDeliveryRepository push,
            NotificationInstallationRetentionService installations, NotificationRetentionProperties properties,
            PlatformTransactionManager transactions, @Qualifier("notificationRetentionClock") ObjectProvider<Clock> clocks) {
        this.repository = repository; this.push = push; this.installations = installations; this.properties = properties;
        tx = new TransactionTemplate(transactions); clock = clocks.getIfAvailable(Clock::systemUTC);
    }

    public Result purgeExpired() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Notification retention cannot join a business transaction");
        int receipts = 0;
        for (UUID id : repository.receiptsDue(now(), properties.batchSize()))
            if (Boolean.TRUE.equals(tx.execute(status -> redactReceipt(id)))) receipts++;
        int events = tx.execute(status -> repository.redactEvents(now(), properties.batchSize()));
        int bindings = installations.purgeInvalidAccounts(now(), properties.batchSize());
        return new Result(events, receipts, bindings);
    }

    private boolean redactReceipt(UUID id) {
        var preliminary = push.receipt(id, false).orElse(null);
        if (preliminary == null) return false;
        var attempt = push.attempt(preliminary.attemptId(), false).orElse(null);
        if (attempt == null || !repository.tryLockReceiptScope(attempt.scope(), attempt.id(), id)) return false;
        var current = push.receipt(id, false).orElse(null);
        if (current == null) return false;
        Instant at = now();
        boolean unfinished = "PENDING".equals(current.state()) || "LEASED".equals(current.state());
        if (!repository.redactReceipt(id, at)) return false;
        var latest = push.attempt(attempt.id(), false).orElse(null);
        if (unfinished && latest != null && "HANDED_OFF".equals(latest.state())
                && latest.sendAttempts() == current.sendSequence()) {
            push.state(latest.id(), "RECEIPT_UNKNOWN", "INVALID_RESPONSE", at, at);
            push.summarize(latest.scope().deliveryId(), at);
        }
        return true;
    }
    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
}
