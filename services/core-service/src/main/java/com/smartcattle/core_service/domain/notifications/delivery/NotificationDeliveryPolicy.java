package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;

/** Pure scheduling for external channels; never hides or delays the passive inbox. */
final class NotificationDeliveryPolicy {
    Instant nextAllowedAt(NotificationPreferences preferences, Instant at) {
        ZoneId zone = validate(preferences, at);
        if (!preferences.quietHoursEnabled()) return at;
        var local = at.atZone(zone);
        LocalTime now = local.toLocalTime();
        LocalTime start = preferences.quietHoursStart();
        LocalTime end = preferences.quietHoursEnd();
        boolean overnight = start.isAfter(end);
        boolean quiet = overnight ? !now.isBefore(start) || now.isBefore(end)
                : !now.isBefore(start) && now.isBefore(end);
        if (!quiet) return at;
        LocalDate date = local.toLocalDate();
        if (overnight && !now.isBefore(start)) date = date.plusDays(1);
        return resolveEnd(date.atTime(end), zone, at);
    }

    Optional<Instant> nextAttempt(NotificationPreferences preferences, Instant at, Instant expiresAt) {
        if (expiresAt == null) throw new IllegalArgumentException("Event expiry is required");
        Instant next = nextAllowedAt(preferences, at);
        return next.isBefore(expiresAt) ? Optional.of(next) : Optional.empty();
    }

    private static Instant resolveEnd(LocalDateTime end, ZoneId zone, Instant at) {
        var rules = zone.getRules();
        var offsets = rules.getValidOffsets(end);
        if (offsets.isEmpty()) {
            // A nonexistent wall-clock end means the first valid instant after the gap, not end+gap.
            return rules.getTransition(end).getInstant();
        }
        // In an overlap, choose the first occurrence not already passed (possibly the second offset).
        return offsets.stream().map(end::toInstant).filter(candidate -> !candidate.isBefore(at))
                .min(Instant::compareTo).orElseThrow(() -> new IllegalArgumentException("Quiet-hour end is in the past"));
    }

    private static ZoneId validate(NotificationPreferences preferences, Instant at) {
        if (preferences == null || at == null || preferences.quietHoursEnabled() == null || preferences.timeZone() == null) {
            throw new IllegalArgumentException("Notification preferences and current time are required");
        }
        LocalTime start = preferences.quietHoursStart();
        LocalTime end = preferences.quietHoursEnd();
        if (preferences.quietHoursEnabled()
                ? start == null || end == null || start.equals(end)
                : start != null || end != null) {
            throw new IllegalArgumentException("Invalid quiet-hour window");
        }
        try { return ZoneId.of(preferences.timeZone()); }
        catch (DateTimeException invalid) { throw new IllegalArgumentException("Invalid notification time zone", invalid); }
    }
}
