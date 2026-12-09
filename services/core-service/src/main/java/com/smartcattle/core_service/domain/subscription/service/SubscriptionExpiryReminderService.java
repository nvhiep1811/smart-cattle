package com.smartcattle.core_service.domain.subscription.service;

import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SubscriptionExpiryReminderService {
    private final OwnerSubscriptionNotices ownerNotices;

    @Scheduled(fixedDelayString = "${app.subscription.email-reminders.scan-delay:PT30M}")
    public void scan() {
        scanAt(Instant.now());
    }

    public void scanAt(Instant now) {
        ownerNotices.scanAt(now);
    }
}
