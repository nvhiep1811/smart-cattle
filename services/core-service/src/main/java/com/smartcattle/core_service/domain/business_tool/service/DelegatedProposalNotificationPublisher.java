package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Stored;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Decision;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalNotificationRepository;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Canonical alerts participate in the source transaction, without external IO or alternative execution authority. */
@Component @RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class DelegatedProposalNotificationPublisher {
    private final DelegatedProposalNotificationRepository notifications;
    private final NotificationEvents events;
    public void created(Stored stored) { publish(stored, Code.DELEGATED_CREATED); }
    public void decided(Stored stored) {
        if (stored.decision() == null) return;
        if (stored.decision() == Decision.WITHDRAW) {
            publish(stored, Code.DELEGATED_WITHDRAWN); return;
        }
        publish(stored, Code.DELEGATED_DECIDED);
    }
    public void succeeded(Stored stored) {
        publish(stored, Code.DELEGATED_SUCCEEDED);
    }
    private void publish(Stored stored, Code code) {
        var root = stored.proposal();
        for (var recipient : notifications.recipients(root.farmId(), root.id(), code)) {
            Instant expiry = Instant.now().plus(24, ChronoUnit.HOURS);
            if (code == Code.DELEGATED_CREATED && recipient.sourceExpiry().isBefore(expiry)) expiry = recipient.sourceExpiry();
            if (!expiry.isAfter(Instant.now())) continue;
            events.publish(new NotificationEvent(root.farmId(), recipient.userId(), recipient.membershipId(), code,
                    root.id(), recipient.revision(), recipient.actor(), recipient.params(), expiry));
        }
    }
}
