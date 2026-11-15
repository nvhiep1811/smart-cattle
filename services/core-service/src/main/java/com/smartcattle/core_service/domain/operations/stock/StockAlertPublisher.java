package com.smartcattle.core_service.domain.operations.stock;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class StockAlertPublisher {
    private final StockNotificationAuthority authority;
    private final NotificationEvents events;

    public void lowStock(UUID farmId, UUID stockItemId) {
        Instant expiry = Instant.now().plus(24, ChronoUnit.HOURS);
        for (var recipient : authority.recipients(farmId, stockItemId)) {
            events.publish(new NotificationEvent(
                    farmId,
                    recipient.userId(),
                    recipient.membershipId(),
                    Code.LOW_STOCK,
                    stockItemId,
                    recipient.revision(),
                    null,
                    StockNotificationAuthority.params(recipient),
                    expiry));
        }
    }
}
