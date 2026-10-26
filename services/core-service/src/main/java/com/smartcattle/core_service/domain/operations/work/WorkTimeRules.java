package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Rule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Half-open interval arithmetic; daily rules are compared without expanding their horizon. */
public final class WorkTimeRules {
    private static final long DAY_NANOS = 86_400_000_000_000L;
    private WorkTimeRules() { }

    public static boolean overlaps(Window a, Window b) {
        return a.startsAt().isBefore(b.endsAt()) && b.startsAt().isBefore(a.endsAt());
    }

    public static boolean intersects(Rule a, Rule b) {
        long aStart = a.startTime().toNanoOfDay();
        long aEnd = aStart + a.durationMinutes() * 60_000_000_000L;
        for (int offset = -1; offset <= 1; offset++) {
            long bStart = b.startTime().toNanoOfDay() + offset * DAY_NANOS;
            long bEnd = bStart + b.durationMinutes() * 60_000_000_000L;
            if (aStart >= bEnd || bStart >= aEnd) continue;
            // An A date d and a B date d+offset must both exist in their date domains.
            long first = Math.max(a.firstDate().toEpochDay(), b.firstDate().toEpochDay() - offset);
            long last = Math.min(lastDay(a), lastDay(b) - offset);
            if (first <= last) return true;
        }
        return false;
    }

    private static long lastDay(Rule rule) {
        return (rule.lastDate() == null ? LocalDate.MAX : rule.lastDate()).toEpochDay();
    }

    public static Optional<Window> firstFree(Window requested, LocalDateTime searchUntil, List<Window> busy) {
        if (searchUntil == null || searchUntil.isBefore(requested.endsAt())
                || searchUntil.getNano() % 1_000 != 0) {
            throw new IllegalArgumentException("Search must contain the full requested work window");
        }
        LocalDateTime start = requested.startsAt();
        for (Window occupied : busy.stream().sorted(Comparator.comparing(Window::startsAt)).toList()) {
            LocalDateTime end = start.plus(requested.duration());
            if (!end.isAfter(occupied.startsAt())) break;
            if (start.isBefore(occupied.endsAt())) start = occupied.endsAt();
            if (start.plus(requested.duration()).isAfter(searchUntil)) return Optional.empty();
        }
        LocalDateTime end = start.plus(requested.duration());
        return end.isAfter(searchUntil) ? Optional.empty() : Optional.of(new Window(start, end));
    }
}
