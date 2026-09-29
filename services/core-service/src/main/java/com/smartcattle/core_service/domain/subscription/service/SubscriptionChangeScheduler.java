package com.smartcattle.core_service.domain.subscription.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class SubscriptionChangeScheduler {
    private final SubscriptionChangeActivationService changes;
    private final SubscriptionCancellationActivationService cancellations;

    @Scheduled(fixedDelayString = "${app.subscription.changes.scan-delay:PT1M}",
            initialDelayString = "${app.subscription.changes.scan-delay:PT1M}")
    public void scan() {
        try {
            changes.activateDue();
        } catch (RuntimeException failure) {
            log.warn("Scheduled subscription changes were not fully activated", failure);
        }
        try {
            cancellations.activateDue();
        } catch (RuntimeException failure) {
            log.warn("Scheduled subscription cancellations were not fully activated", failure);
        }
    }
}
