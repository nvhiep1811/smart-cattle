package com.smartcattle.core_service.domain.platform.activity;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The console's calendar: the business zone the rest of the service uses ({@code operations.business-zone}), and a
 * clock tests can replace. Activity days, report windows and "as of" dates are all days of this zone.
 */
@Component
public class PlatformTime {
    private final ZoneId zone;
    private final Clock clock;

    @Autowired
    public PlatformTime(@Value("${operations.business-zone:Asia/Ho_Chi_Minh}") String zone) {
        this(ZoneId.of(zone), Clock.systemUTC());
    }

    public PlatformTime(ZoneId zone, Clock clock) {
        this.zone = zone;
        this.clock = clock;
    }

    public ZoneId zone() { return zone; }

    public Instant now() { return clock.instant(); }

    public LocalDate today() { return LocalDate.now(clock.withZone(zone)); }

    /** The instant a business day starts. */
    public Instant startOf(LocalDate day) { return day.atStartOfDay(zone).toInstant(); }

    /** The instant just after a business day ends (the next day's start). */
    public Instant endOf(LocalDate day) { return startOf(day.plusDays(1)); }
}
