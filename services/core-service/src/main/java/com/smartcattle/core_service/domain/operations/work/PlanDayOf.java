package com.smartcattle.core_service.domain.operations.work;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * The day of a plan (a lot's care plan, or a sick cow's treatment plan) a task was handed out for: such work keeps its
 * day, so the plan and the day's work always agree. Implemented by the acceptance module, which keeps the link.
 */
public interface PlanDayOf {
    /** The plan day the task belongs to; empty for work outside any plan. */
    Optional<LocalDate> planDay(UUID farm, UUID task);
}
