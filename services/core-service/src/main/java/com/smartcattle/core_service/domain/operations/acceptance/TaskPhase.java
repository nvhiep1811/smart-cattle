package com.smartcattle.core_service.domain.operations.acceptance;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * The one phase and one lateness of a task (spec docs/superpowers/specs/2026-11-29-trang-thai-viec-design.md): worked
 * out on the server from the facts kept (status, review, report, times, late line) at the time asked, so the owner
 * portal, the field app and the points book read the same thing. Nothing here is stored.
 */
public final class TaskPhase {
    private TaskPhase() { }

    /** Where the work stands, in the order the facts are looked at. */
    public enum Phase { UPCOMING, DUE, IN_PROGRESS, BLOCKED, SUBMITTED, RETURNED, DONE, CANCELLED }

    /** OVERDUE is the only lateness that costs points (and the only one shown as "Trễ"); START_LATE is told, not charged. */
    public enum Late { NONE, START_LATE, OVERDUE }

    /**
     * What is kept of a task. dueAt is the end it is judged by (the redo deadline of work sent back); finishedAt when it
     * was handed in or completed; charged when a late line was written; excused when the owner excused it.
     */
    public record Facts(String status, String review, boolean blocked, LocalDateTime startsAt, LocalDateTime dueAt,
            LocalDateTime startedAt, LocalDateTime finishedAt, boolean charged, boolean excused) { }

    public record Lateness(Late kind, long minutes, boolean charged, boolean excused) { }

    public record Result(Phase phase, Lateness lateness) { }

    public static Result of(Facts f, LocalDateTime now) {
        Phase phase = phase(f, now);
        return new Result(phase, lateness(f, phase, now));
    }

    private static Phase phase(Facts f, LocalDateTime now) {
        if ("CANCELLED".equals(f.status())) return Phase.CANCELLED;
        if ("COMPLETED".equals(f.status())) return Phase.DONE;
        if ("SUBMITTED".equals(f.review())) return Phase.SUBMITTED;
        if ("RETURNED".equals(f.review())) return Phase.RETURNED;
        if (f.blocked()) return Phase.BLOCKED;
        if ("IN_PROGRESS".equals(f.status())) return Phase.IN_PROGRESS;
        return f.startsAt() != null && !now.isBefore(f.startsAt()) ? Phase.DUE : Phase.UPCOMING;
    }

    private static Lateness lateness(Facts f, Phase phase, LocalDateTime now) {
        if (phase == Phase.CANCELLED) return none(f);
        boolean open = phase != Phase.DONE && phase != Phase.SUBMITTED;
        // Charged once, it stays late: measured to when it was finished, or to now while still open.
        if (f.charged() && f.dueAt() != null)
            return new Lateness(Late.OVERDUE, minutes(f.dueAt(), f.finishedAt() != null && !open ? f.finishedAt() : now), true, f.excused());
        // Still open past its end: the late scan charges it within minutes.
        if (open && f.dueAt() != null && now.isAfter(f.dueAt()))
            return new Lateness(Late.OVERDUE, minutes(f.dueAt(), now), false, f.excused());
        if (f.startsAt() != null) {
            if (f.startedAt() != null && f.startedAt().isAfter(f.startsAt()))
                return late(Late.START_LATE, minutes(f.startsAt(), f.startedAt()), f);
            if (f.startedAt() == null && open && now.isAfter(f.startsAt()))
                return late(Late.START_LATE, minutes(f.startsAt(), now), f);
        }
        return none(f);
    }

    private static Lateness late(Late kind, long minutes, Facts f) {
        return minutes < 1 ? none(f) : new Lateness(kind, minutes, false, f.excused());
    }

    private static Lateness none(Facts f) { return new Lateness(Late.NONE, 0, f.charged(), f.excused()); }

    private static long minutes(LocalDateTime from, LocalDateTime to) { return Math.max(0, Duration.between(from, to).toMinutes()); }
}
