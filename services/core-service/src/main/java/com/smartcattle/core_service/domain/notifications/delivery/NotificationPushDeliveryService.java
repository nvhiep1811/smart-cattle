package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.config.properties.PushDeliveryProperties;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import com.smartcattle.core_service.domain.notifications.api.PushInstallations;
import com.smartcattle.core_service.domain.notifications.api.PushInstallations.Reference;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Channel;
import com.smartcattle.core_service.domain.notifications.event.NotificationEventRepository;
import com.smartcattle.core_service.domain.notifications.event.NotificationEventRepository.CurrentEvent;
import com.smartcattle.core_service.domain.notifications.repository.NotificationPreferenceRepository;
import com.smartcattle.core_service.integration.push.PushSender;
import com.smartcattle.core_service.integration.push.PushSender.Failure;
import com.smartcattle.core_service.integration.push.PushSender.Message;
import com.smartcattle.core_service.integration.push.PushSender.Outcome;
import com.smartcattle.core_service.integration.push.PushSender.Ticket;
import com.smartcattle.core_service.integration.push.PushSender.Receipt;
import com.smartcattle.core_service.domain.notifications.delivery.NotificationPushDeliveryRepository.ReceiptRow;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Leased external delivery. The final checked handoff cannot be recalled once provider IO starts. */
@Service
public class NotificationPushDeliveryService {
    private final NotificationPushDeliveryRepository repository;
    private final NotificationEventRepository events;
    private final NotificationPreferenceRepository preferences;
    private final PushInstallations installations;
    private final PushDeliveryProperties properties;
    private final ObjectProvider<PushSender> senders;
    private final Map<Code, NotificationResourceAuthority> authorities;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final MeterRegistry meters;
    private final NotificationDeliveryPolicy policy = new NotificationDeliveryPolicy();
    private record Claimed(UUID attempt, UUID lease, Reference reference, Message message, Instant startedAt) { }
    private record ReceiptClaim(UUID id, UUID attemptId, UUID lease, String receiptId, Reference reference) { }

    public NotificationPushDeliveryService(NotificationPushDeliveryRepository repository, NotificationEventRepository events,
            NotificationPreferenceRepository preferences, PushInstallations installations, PushDeliveryProperties properties,
            ObjectProvider<PushSender> senders, List<NotificationResourceAuthority> sources, PlatformTransactionManager transactions,
            @Qualifier("notificationDeliveryClock") ObjectProvider<Clock> clocks, MeterRegistry meters) {
        this.repository = repository; this.events = events; this.preferences = preferences; this.installations = installations;
        this.properties = properties; this.senders = senders; this.tx = new TransactionTemplate(transactions);
        this.clock = clocks.getIfAvailable(Clock::systemUTC); this.meters = meters;
        var registry = new EnumMap<Code, NotificationResourceAuthority>(Code.class);
        for (var source : sources) for (var code : source.codes())
            if (registry.putIfAbsent(code, source) != null) throw new IllegalArgumentException("Duplicate notification authority");
        authorities = Map.copyOf(registry);
    }

    public int dispatchBatch() {
        outsideTransaction();
        var sender = senders.getIfAvailable();
        if (!properties.enabled() || sender == null) return 0;
        for (UUID parent : repository.parentsDue(now(), properties.batchSize())) tx.executeWithoutResult(status -> bind(parent));
        int dispatched = 0;
        for (UUID id : repository.attemptsDue(now(), properties.batchSize())) {
            var claim = tx.execute(status -> claim(id));
            if (claim == null) continue;
            Ticket ticket;
            try {
                var result = sender.send(List.of(claim.message()));
                ticket = result != null && result.size() == 1 && validTicket(result.getFirst(), id)
                        ? result.getFirst() : new Ticket(id, Outcome.RETRY, null, Failure.INVALID_RESPONSE);
            } catch (RuntimeException unavailable) { ticket = new Ticket(id, Outcome.RETRY, null, Failure.TEMPORARY); }
            Ticket outcome = ticket;
            tx.executeWithoutResult(status -> finish(claim, outcome));
            metric("send", ticket.outcome().name()); dispatched++;
        }
        return dispatched;
    }

    public int pollReceipts() {
        outsideTransaction(); var sender = senders.getIfAvailable();
        if (!properties.enabled() || sender == null) return 0;
        int polled = 0;
        for (UUID id : repository.receiptsDue(now(), properties.batchSize())) {
            var claim = tx.execute(status -> claimReceipt(id));
            if (claim == null) continue;
            Receipt result;
            try {
                var response = sender.receipts(Set.of(claim.receiptId()));
                result = response != null && response.size() == 1 && validReceipt(response.get(claim.receiptId()), claim.receiptId())
                        ? response.get(claim.receiptId()) : new Receipt(claim.receiptId(), Outcome.RETRY, Failure.INVALID_RESPONSE);
            } catch (RuntimeException unavailable) { result = new Receipt(claim.receiptId(), Outcome.RETRY, Failure.TEMPORARY); }
            Receipt outcome = result; tx.executeWithoutResult(status -> finishReceipt(claim, outcome));
            metric("receipt", result.outcome().name()); polled++;
        }
        return polled;
    }

    private ReceiptClaim claimReceipt(UUID id) {
        var preliminary = repository.receipt(id, false).orElse(null);
        if (preliminary == null) return null;
        var attempt = repository.attempt(preliminary.attemptId(), false).orElse(null);
        if (attempt == null) return null;
        repository.lockScope(attempt.scope()); installations.lock(attempt.reference());
        var row = repository.attempt(attempt.id(), true).orElse(null);
        var ticket = repository.receipt(id, true).orElse(null); Instant now = now();
        if (ticket == null || !receiptDue(ticket, now)) return null;
        if (row == null || row.sendAttempts() != ticket.sendSequence() || !"HANDED_OFF".equals(row.state())) {
            repository.receiptState(id, "CANCELLED", Failure.NONE.name(), now); return null;
        }
        if (!ticket.deadline().isAfter(now) || ticket.pollAttempts() >= properties.maxAttempts()) {
            repository.receiptState(id, "UNKNOWN", Failure.INVALID_RESPONSE.name(), now);
            end(row, "RECEIPT_UNKNOWN", Failure.INVALID_RESPONSE, now, now); return null;
        }
        UUID lease = UUID.randomUUID(); repository.leaseReceipt(id, lease, now.plus(properties.leaseDuration()));
        return new ReceiptClaim(id, row.id(), lease, ticket.receiptId(), row.reference());
    }

    private void finishReceipt(ReceiptClaim claim, Receipt result) {
        var preliminary = repository.attempt(claim.attemptId(), false).orElse(null);
        if (preliminary == null) return;
        repository.lockScope(preliminary.scope()); installations.lock(claim.reference());
        var row = repository.attempt(claim.attemptId(), true).orElse(null);
        var ticket = repository.receipt(claim.id(), true).orElse(null); Instant now = now();
        if (row == null || ticket == null || !"LEASED".equals(ticket.state()) || !claim.lease().equals(ticket.leaseToken())
                || !ticket.leaseUntil().isAfter(now) || row.sendAttempts() != ticket.sendSequence() || !"HANDED_OFF".equals(row.state())) {
            metric("receipt", "FENCED"); return;
        }
        if (!ticket.deadline().isAfter(now)) {
            repository.receiptState(ticket.id(), "UNKNOWN", Failure.INVALID_RESPONSE.name(), now);
            end(row, "RECEIPT_UNKNOWN", Failure.INVALID_RESPONSE, now, now); return;
        }
        if (result.outcome() == Outcome.ACCEPTED) {
            repository.receiptState(ticket.id(), "OK", Failure.NONE.name(), now); end(row, "RECEIPT_OK", Failure.NONE, now, now); return;
        }
        boolean actualNegative = Set.of(Failure.DEVICE_NOT_REGISTERED, Failure.MESSAGE_TOO_BIG,
                Failure.INVALID_CREDENTIALS, Failure.MESSAGE_RATE_EXCEEDED).contains(result.failure());
        if (actualNegative) {
            repository.receiptState(ticket.id(), "ERROR", result.failure().name(), now);
            Instant next = backoff(now, row.sendAttempts());
            boolean retry = result.failure() == Failure.MESSAGE_RATE_EXCEEDED && row.sendAttempts() < properties.maxAttempts()
                    && row.scope().expiresAt().isAfter(next);
            end(row, retry ? "PENDING" : row.scope().expiresAt().isAfter(now) ? "FAILED" : "EXPIRED", result.failure(), retry ? next : now, now);
            if (result.failure() == Failure.DEVICE_NOT_REGISTERED) installations.disable(claim.reference(), now);
        } else {
            // A failed/missing receipt LOOKUP is not evidence the message failed. Never resend it on that basis.
            Instant next = backoff(now, ticket.pollAttempts());
            boolean retry = result.outcome() == Outcome.RETRY && ticket.pollAttempts() < properties.maxAttempts() && next.isBefore(ticket.deadline());
            repository.receiptState(ticket.id(), retry ? "PENDING" : "UNKNOWN", result.failure().name(), next);
            if (!retry) end(row, "RECEIPT_UNKNOWN", result.failure(), now, now);
        }
    }

    private void bind(UUID parent) {
        var scope = repository.scope(parent).orElse(null);
        if (scope == null) return;
        repository.lockScope(scope); Instant now = now();
        if (!repository.unboundDue(parent, now)) return;
        var current = events.current(scope.eventId(), scope.userId(), now).orElse(null);
        if (!current(current)) { repository.parentState(parent, scope.expiresAt().isAfter(now) ? "CANCELLED" : "EXPIRED", now); return; }
        Instant allowed = allowed(current, now);
        if (allowed == null) { repository.parentState(parent, "CANCELLED", now); return; }
        if (!allowed.isBefore(scope.expiresAt())) { repository.parentState(parent, "EXPIRED", now); return; }
        if (allowed.isAfter(now)) { repository.deferParent(parent, allowed); return; }
        var refs = installations.candidates(scope.userId(), current.tokenVersion(), current.authenticationCutoff());
        repository.bind(scope, refs, now);
    }

    private Claimed claim(UUID id) {
        var preliminary = repository.attempt(id, false).orElse(null);
        if (preliminary == null) return null;
        var scope = preliminary.scope(); repository.lockScope(scope);
        installations.lock(preliminary.reference());
        var row = repository.attempt(id, true).orElse(null); Instant now = now();
        if (row == null || !repository.due(id, now)) return null;
        var current = events.current(scope.eventId(), scope.userId(), now).orElse(null);
        if (current != null) {
            preferences.lock(current.event().recipientMembershipId());
            now = now(); current = events.current(scope.eventId(), scope.userId(), now).orElse(null);
        }
        if (!current(current)) { end(row, scope.expiresAt().isAfter(now) ? "CANCELLED" : "EXPIRED", Failure.NONE, now, now); return null; }
        Instant allowed = allowed(current, now);
        if (allowed == null) { end(row, "CANCELLED", Failure.NONE, now, now); return null; }
        if (!allowed.isBefore(scope.expiresAt())) { end(row, "EXPIRED", Failure.EXPIRED, now, now); return null; }
        if (allowed.isAfter(now)) { end(row, "PENDING", Failure.NONE, allowed, now); return null; }
        if (row.sendAttempts() >= properties.maxAttempts()) { end(row, "FAILED", Failure.TEMPORARY, now, now); return null; }
        PushInstallations.Destination destination;
        try { destination = installations.resolve(row.reference(), current.tokenVersion(), current.authenticationCutoff()).orElse(null); }
        catch (IllegalArgumentException invalidMaterial) { end(row, "FAILED", Failure.INVALID_PAYLOAD, now, now); return null; }
        // Read time again after all potentially blocking installation/attempt/source accesses.
        now = now();
        if (destination == null) { end(row, "CANCELLED", Failure.NONE, now, now); return null; }
        if (!scope.expiresAt().isAfter(now)) { end(row, "EXPIRED", Failure.EXPIRED, now, now); return null; }
        // Authority/crypto work may span the quiet-hours boundary; use the final handoff time too.
        Instant finalAllowed = allowed(current, now);
        if (finalAllowed == null) { end(row, "CANCELLED", Failure.NONE, now, now); return null; }
        if (!finalAllowed.isBefore(scope.expiresAt())) { end(row, "EXPIRED", Failure.EXPIRED, now, now); return null; }
        if (finalAllowed.isAfter(now)) { end(row, "PENDING", Failure.NONE, finalAllowed, now); return null; }
        UUID lease = UUID.randomUUID(); repository.lease(id, lease, now, now.plus(properties.leaseDuration()));
        return new Claimed(id, lease, row.reference(), new Message(id, scope.eventId(), destination.token(), destination.locale(), scope.expiresAt()), now);
    }

    private void finish(Claimed claim, Ticket ticket) {
        var preliminary = repository.attempt(claim.attempt(), false).orElse(null);
        if (preliminary == null) return;
        repository.lockScope(preliminary.scope()); installations.lock(claim.reference());
        var row = repository.attempt(claim.attempt(), true).orElse(null); Instant now = now();
        if (row == null || !"LEASED".equals(row.state()) || !claim.lease().equals(row.leaseToken()) || !row.leaseUntil().isAfter(now)) {
            metric("send", "FENCED"); return;
        }
        if (ticket.outcome() == Outcome.ACCEPTED) {
            boolean recorded = repository.ticket(row.id(), row.sendAttempts(), ticket.receiptId(), now,
                    now.plus(properties.receiptDelay()), claim.startedAt().plusSeconds(86400));
            end(row, recorded ? "HANDED_OFF" : "FAILED", recorded ? Failure.NONE : Failure.INVALID_RESPONSE, now, now);
        } else if (ticket.outcome() == Outcome.RETRY && row.sendAttempts() < properties.maxAttempts() && row.scope().expiresAt().isAfter(backoff(now, row.sendAttempts()))) {
            end(row, "PENDING", ticket.failure(), backoff(now, row.sendAttempts()), now);
        } else {
            end(row, ticket.outcome() == Outcome.EXPIRED || !row.scope().expiresAt().isAfter(now) ? "EXPIRED" : "FAILED", ticket.failure(), now, now);
            if (ticket.failure() == Failure.DEVICE_NOT_REGISTERED) installations.disable(claim.reference(), now);
        }
    }
    private void end(NotificationPushDeliveryRepository.Attempt row, String state, Failure failure, Instant next, Instant now) {
        repository.state(row.id(), state, failure.name(), next, now); repository.summarize(row.scope().deliveryId(), now);
    }
    private boolean current(CurrentEvent row) {
        if (row == null) return false;
        var authority = authorities.get(row.event().code());
        return authority != null && authority.isCurrent(row.event());
    }
    private Instant allowed(CurrentEvent row, Instant now) {
        var selected = preferences.find(row.event().recipientMembershipId()).orElse(null);
        if (selected == null || !selected.channels().contains(Channel.PUSH) || !selected.enabledTypes().contains(row.event().code().type())) return null;
        return policy.nextAllowedAt(selected, now);
    }
    private Instant backoff(Instant now, int sequence) { return now.plus(properties.retryBaseDelay().multipliedBy(1L << Math.min(10, Math.max(0, sequence - 1)))); }
    private boolean validTicket(Ticket value, UUID id) {
        return value != null && id.equals(value.messageId()) && value.outcome() != null && value.failure() != null
                && (value.outcome() != Outcome.ACCEPTED || (value.failure() == Failure.NONE && value.receiptId() != null
                    && value.receiptId().matches("[A-Za-z0-9._:-]{1,256}")));
    }
    private boolean validReceipt(Receipt value, String id) {
        return value != null && id.equals(value.receiptId()) && value.outcome() != null && value.failure() != null
                && (value.outcome() != Outcome.ACCEPTED || value.failure() == Failure.NONE);
    }
    private boolean receiptDue(ReceiptRow ticket, Instant now) {
        return "PENDING".equals(ticket.state()) ? !ticket.nextPollAt().isAfter(now)
                : "LEASED".equals(ticket.state()) && !ticket.leaseUntil().isAfter(now);
    }
    private void metric(String phase, String outcome) { meters.counter("smartcattle.notification.push", "phase", phase, "outcome", outcome).increment(); }
    // PostgreSQL TIMESTAMPTZ stores microseconds. Persist and compare at the same precision.
    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
    private void outsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Push dispatcher cannot run inside a business transaction");
    }
}
