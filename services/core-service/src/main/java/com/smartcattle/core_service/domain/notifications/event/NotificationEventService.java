package com.smartcattle.core_service.domain.notifications.event;

import com.smartcattle.core_service.domain.auth.api.VerifiedMailboxes;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Channel;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Type;
import com.smartcattle.core_service.domain.notifications.repository.NotificationPreferenceRepository;
import com.smartcattle.core_service.domain.notifications.dto.NotificationView;
import com.smartcattle.core_service.domain.notifications.service.NotificationPresentation;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationEventService implements NotificationEvents {
    private final Map<Code, NotificationResourceAuthority> authorities;
    private final NotificationEventRepository events;
    private final NotificationPreferenceRepository preferences;
    private final VerifiedMailboxes mailboxes;
    private final NotificationPresentation presentation;

    public NotificationEventService(List<NotificationResourceAuthority> sources, NotificationEventRepository events,
            NotificationPreferenceRepository preferences, VerifiedMailboxes mailboxes, NotificationPresentation presentation) {
        var registry = new EnumMap<Code, NotificationResourceAuthority>(Code.class);
        for (var source : sources) for (var code : source.codes()) {
            if (registry.putIfAbsent(code, source) != null) throw new IllegalArgumentException("Duplicate notification authority: " + code);
        }
        this.authorities = Map.copyOf(registry); this.events = events; this.preferences = preferences;
        this.mailboxes = mailboxes; this.presentation = presentation;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(NotificationEvent event) {
        var authority = authorities.get(event.code());
        Instant at = Instant.now();
        if (authority == null || !event.expiresAt().isAfter(at) || event.expiresAt().isAfter(at.plus(24, ChronoUnit.HOURS))
                || !authority.isCurrent(event)) throw new IllegalArgumentException("Notification resource binding is not current");
        var inserted = events.insert(event, at);
        if (inserted.isEmpty()) return; // Replay is not permission to backfill newly enabled channels.
        var selected = preferences.find(event.recipientMembershipId()).orElseGet(() -> new NotificationPreferences(
                EnumSet.allOf(Type.class), Set.of(Channel.IN_APP), false, null, null, "Asia/Ho_Chi_Minh"));
        if (!selected.enabledTypes().contains(event.code().type())) return;
        var id = inserted.orElseThrow();
        if (selected.channels().contains(Channel.IN_APP)) {
            boolean high = (event.code() == Code.HEALTH_RECORDED && "SEVERE".equals(event.params().get("severity")))
                    || (event.code() == Code.FIELD_REQUEST_CREATED && "URGENT".equals(event.params().get("urgency")))
                    || event.code() == Code.LOW_STOCK;
            String priority = high ? "HIGH" : "NORMAL";
            var view = presentation.present(new NotificationView(id, event.farmId(), event.code().type().name(),
                    "New notification", "Open the app to view this update.", priority, at, null,
                    event.code().resourceType(), event.resourceId(), event.code().presentationCode(), event.params()), Locale.ENGLISH);
            events.inbox(id, event, at, view.title(), view.content(), priority);
        }
        boolean ownerPlan = "OWNER_PLAN_TERM".equals(event.code().resourceType());
        if (!ownerPlan && selected.channels().contains(Channel.PUSH)) events.delivery(id, event.farmId(), Channel.PUSH, true, at);
        if ((!ownerPlan || event.code() == Code.SUBSCRIPTION_EXPIRY_REMINDER) && selected.channels().contains(Channel.EMAIL))
            events.delivery(id, event.farmId(), Channel.EMAIL,
                mailboxes.current(event.recipientUserId()).isPresent(), at);
    }
}
