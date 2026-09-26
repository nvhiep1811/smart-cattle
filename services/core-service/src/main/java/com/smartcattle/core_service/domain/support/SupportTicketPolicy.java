package com.smartcattle.core_service.domain.support;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Ticket limits and resolution window, configured under app.support.*. */
@Component
public class SupportTicketPolicy {
    private final int activeLimit;
    private final int dailyLimit;
    private final Duration autoCloseAfter;
    private final String zone;

    public SupportTicketPolicy(@Value("${app.support.active-limit:3}") int activeLimit,
            @Value("${app.support.daily-limit:5}") int dailyLimit,
            @Value("${app.support.auto-close-after:PT72H}") Duration autoCloseAfter,
            @Value("${app.support.zone:Asia/Ho_Chi_Minh}") String zone) {
        if (activeLimit < 1 || dailyLimit < 1 || autoCloseAfter.isNegative() || autoCloseAfter.isZero()) {
            throw new IllegalArgumentException("app.support limits must be positive");
        }
        this.activeLimit = activeLimit;
        this.dailyLimit = dailyLimit;
        this.autoCloseAfter = autoCloseAfter;
        this.zone = java.time.ZoneId.of(zone).getId();
    }

    public int activeLimit() { return activeLimit; }
    public int dailyLimit() { return dailyLimit; }
    public Duration autoCloseAfter() { return autoCloseAfter; }
    public String zone() { return zone; }
}
