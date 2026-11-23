package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.config.properties.NotificationEmailProperties;
import com.smartcattle.core_service.domain.auth.api.VerifiedMailboxes;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Channel;
import com.smartcattle.core_service.domain.notifications.event.NotificationEventRepository;
import com.smartcattle.core_service.domain.notifications.event.NotificationEventRepository.CurrentEvent;
import com.smartcattle.core_service.domain.notifications.repository.NotificationPreferenceRepository;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailOutboxHandoffGuard;
import com.smartcattle.core_service.integration.email.EmailOutboxClaimService.ClaimedEmail;
import com.smartcattle.core_service.integration.email.EmailOutboxLeaseService;
import com.smartcattle.core_service.integration.email.EmailOutboxLeaseService.Cancellation;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Canonical EMAIL intents use the existing outbox; no provider IO belongs here. */
@Service
public class NotificationEmailDispatcher implements EmailOutboxHandoffGuard {
    private final NotificationEmailDeliveryRepository repository;
    private final NotificationEventRepository events;
    private final NotificationPreferenceRepository preferences;
    private final VerifiedMailboxes mailboxes;
    private final EmailOutboxService outbox;
    private final EmailOutboxLeaseService leases;
    private final EmailProperties email;
    private final NotificationEmailProperties properties;
    private final Map<Code, NotificationResourceAuthority> authorities;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final MeterRegistry meters;
    private final NotificationDeliveryPolicy policy = new NotificationDeliveryPolicy();

    public NotificationEmailDispatcher(NotificationEmailDeliveryRepository repository, NotificationEventRepository events,
            NotificationPreferenceRepository preferences, VerifiedMailboxes mailboxes, EmailOutboxService outbox, EmailOutboxLeaseService leases,
            EmailProperties email, NotificationEmailProperties properties, List<NotificationResourceAuthority> sources,
            PlatformTransactionManager transactions, @Qualifier("notificationDeliveryClock") ObjectProvider<Clock> clocks, MeterRegistry meters) {
        this.repository = repository; this.events = events; this.preferences = preferences; this.mailboxes = mailboxes;
        this.outbox = outbox; this.leases = leases; this.email = email; this.properties = properties; this.tx = new TransactionTemplate(transactions);
        this.clock = clocks.getIfAvailable(Clock::systemUTC);
        this.meters = meters;
        var registry = new EnumMap<Code, NotificationResourceAuthority>(Code.class);
        for (var source : sources) for (var code : source.codes())
            if (registry.putIfAbsent(code, source) != null) throw new IllegalArgumentException("Duplicate notification authority");
        this.authorities = Map.copyOf(registry);
    }

    public int enqueueBatch() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Notification dispatcher cannot join a business transaction");
        if (!properties.enabled()) return 0;
        for (var bound : repository.boundDue(now(), properties.batchSize())) tx.executeWithoutResult(status -> reconcile(bound));
        int enqueued = 0;
        for (UUID id : repository.due(now(), properties.batchSize()))
            if (Boolean.TRUE.equals(tx.execute(status -> enqueue(id)))) {
                enqueued++;
                meters.counter("smartcattle.notification.email", "phase", "enqueue", "outcome", "QUEUED").increment();
            }
        return enqueued;
    }

    private void reconcile(NotificationEmailDeliveryRepository.Bound bound) {
        var scope = repository.scope(bound.deliveryId()).orElse(null);
        if (scope == null) return;
        repository.lock(scope);
        if (!repository.pending(scope.deliveryId())) return;
        var result = leases.result(bound.outboxId()).orElse(null); Instant now = now();
        if (result == null) { repository.state(scope.deliveryId(), "FAILED", now); return; }
        String state = switch (result.state()) {
            case SENT -> "HANDED_OFF";
            case CANCELED -> "CANCELLED";
            case DEAD -> "EMAIL_EXPIRED".equals(result.errorCode()) || "EMAIL_NOTIFICATION_EXPIRED".equals(result.errorCode()) ? "EXPIRED" : "FAILED";
            case PENDING, SENDING -> null;
        };
        if (state != null) repository.state(scope.deliveryId(), state, now);
        else repository.defer(scope.deliveryId(), now.plusSeconds(30));
    }

    @Override public Set<EmailTemplate> templates() {
        return Set.of(EmailTemplate.FARM_NOTIFICATION, EmailTemplate.SUPPORT_TICKET_UPDATE, EmailTemplate.VACCINATION_REVIEW_NOTICE);
    }

    @Override public boolean allow(ClaimedEmail claim) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Email handoff guard cannot join a business transaction");
        return Boolean.TRUE.equals(tx.execute(status -> authorize(claim)));
    }

    private boolean authorize(ClaimedEmail claim) {
        var scope = repository.scopeForOutbox(claim.id()).orElse(null);
        if (scope == null) {
            var window = leases.lock(claim).orElse(null); Instant now = now();
            if (window != null && window.liveAt(now)) leases.cancel(claim, now, Cancellation.UNBOUND);
            return false;
        }
        repository.lock(scope);
        var current = events.current(scope.eventId(), scope.userId(), now()).orElse(null);
        if (current != null) preferences.lock(current.event().recipientMembershipId());
        var window = leases.lock(claim).orElse(null); Instant now = now();
        if (window == null || !window.liveAt(now)) return false;
        current = events.current(scope.eventId(), scope.userId(), now).orElse(null);
        boolean authorized = current(current); now = now();
        if (!window.liveAt(now)) return false;
        if (!scope.expiresAt().isAfter(now) || window.expiresAt() == null || !window.expiresAt().isAfter(now)) {
            leases.cancel(claim, now, Cancellation.EXPIRED); repository.state(scope.deliveryId(), "EXPIRED", now); return false;
        }
        if (!authorized || !repository.pending(scope.deliveryId())) {
            leases.cancel(claim, now, Cancellation.REVOKED);
            if (repository.pending(scope.deliveryId())) repository.state(scope.deliveryId(), "CANCELLED", now);
            return false;
        }
        if (!properties.enabled()) { leases.defer(claim, now, now.plusSeconds(30)); return false; }
        String recipient = mailboxes.current(scope.userId()).orElse(null);
        if (recipient == null || !recipient.equalsIgnoreCase(claim.recipient())) {
            leases.cancel(claim, now, Cancellation.NO_VERIFIED_EMAIL); repository.state(scope.deliveryId(), "SKIPPED_NO_VERIFIED_EMAIL", now); return false;
        }
        now = now(); Instant allowed = allowed(current, now);
        if (!window.liveAt(now)) return false;
        if (allowed == null) {
            leases.cancel(claim, now, Cancellation.REVOKED); repository.state(scope.deliveryId(), "CANCELLED", now); return false;
        }
        if (!allowed.isBefore(scope.expiresAt())) {
            leases.cancel(claim, now, Cancellation.EXPIRED); repository.state(scope.deliveryId(), "EXPIRED", now); return false;
        }
        if (allowed.isAfter(now)) { leases.defer(claim, now, allowed); return false; }
        return true;
    }

    private boolean enqueue(UUID id) {
        var scope = repository.scope(id).orElse(null);
        if (scope == null) return false;
        repository.lock(scope); Instant now = now();
        if (!repository.unboundDue(id, now)) return false;
        var current = events.current(scope.eventId(), scope.userId(), now).orElse(null);
        if (current != null) preferences.lock(current.event().recipientMembershipId());
        now = now(); current = events.current(scope.eventId(), scope.userId(), now).orElse(null);
        if (!current(current)) { repository.state(id, scope.expiresAt().isAfter(now) ? "CANCELLED" : "EXPIRED", now); return false; }
        String recipient = mailboxes.current(scope.userId()).orElse(null);
        if (recipient == null) { repository.state(id, "SKIPPED_NO_VERIFIED_EMAIL", now); return false; }
        now = now(); Instant allowed = allowed(current, now);
        if (allowed == null) { repository.state(id, "CANCELLED", now); return false; }
        if (!allowed.isBefore(scope.expiresAt())) { repository.state(id, "EXPIRED", now); return false; }
        if (allowed.isAfter(now)) { repository.defer(id, allowed); return false; }
        var request = new EmailTemplateRequest(EmailTemplate.FARM_NOTIFICATION, recipient, Locale.forLanguageTag(email.defaultLocale()),
                Map.of("actionUrl", email.requirePublicWebOrigin() + "/notifications/" + scope.eventId()), Map.of(), scope.expiresAt());
        UUID message = outbox.enqueue("notification-email:" + id, request);
        repository.bind(scope, message, now);
        return true;
    }

    private boolean current(CurrentEvent current) {
        var authority = current == null ? null : authorities.get(current.event().code());
        return authority != null && authority.isCurrent(current.event());
    }
    private Instant allowed(CurrentEvent current, Instant at) {
        var selected = preferences.find(current.event().recipientMembershipId()).orElse(null);
        if (selected == null || !selected.channels().contains(Channel.EMAIL) || !selected.enabledTypes().contains(current.event().code().type())) return null;
        return policy.nextAllowedAt(selected, at);
    }
    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
}
