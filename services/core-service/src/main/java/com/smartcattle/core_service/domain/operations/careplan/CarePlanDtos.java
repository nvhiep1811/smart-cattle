package com.smartcattle.core_service.domain.operations.careplan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy;

public final class CarePlanDtos {
    private CarePlanDtos() {}
    public enum TaskKind { FEED, WATER, CARE, VACCINE, WEIGH, CLEAN }

    /**
     * A named stretch of days (Nhập và theo dõi, Khẩu phần A…) with the colour its days take on the calendar and a
     * short note on what it is for; phases never overlap.
     */
    public record Phase(@NotBlank @Size(max = 60) String name, @Min(1) int fromDay, @Min(1) int toDay,
            @Pattern(regexp = "#[0-9a-fA-F]{6}") String color, @Size(max = 200) String note) {}

    /**
     * A fixed task at a time of day from fromDay to toDay, every everyDays days (every day without it; one day when
     * fromDay and toDay are equal). type is one of
     * the shared task types (GET /task-types); without it the type is read from the title, then the kind. reviewLevel
     * and evidence, when set, replace the type's and go with the task to the work task it becomes. A feed task may name
     * the farm's feed (quantity: kg per head each time) and a medicine task its medicine (its unit per head each
     * time); the stock book then counts them ahead for the lots running the plan.
     */
    public record Task(@NotNull TaskKind kind, @NotBlank @Size(max = 120) String title, @NotNull LocalTime time,
            @NotNull @Min(1) @Max(1440) Integer durationMinutes, @Min(1) int fromDay, @Min(1) int toDay,
            @Positive BigDecimal quantity, @Size(max = 20) String unit, @Size(max = 20) String type,
            String reviewLevel, @Size(max = 12) List<TaskTaxonomy.Evidence> evidence, UUID feedTypeId, UUID medicationId,
            @Min(1) @Max(366) Integer everyDays) {
        public Task(TaskKind kind, String title, LocalTime time, Integer durationMinutes, int fromDay, int toDay,
                BigDecimal quantity, String unit) {
            this(kind, title, time, durationMinutes, fromDay, toDay, quantity, unit, null, null, null, null, null, null);
        }

        /** Days from one time to the next. */
        public int every() {
            return everyDays == null ? 1 : everyDays;
        }

        /** Whether the task falls on this day of the plan. */
        public boolean on(int day) {
            return fromDay <= day && day <= toDay && (day - fromDay) % every() == 0;
        }

        /** How many times it falls on the days from..to. */
        public int timesWithin(int from, int to) {
            int first = Math.max(from, fromDay), last = Math.min(to, toDay);
            if (first > last) return 0;
            int start = fromDay + (first - fromDay + every() - 1) / every() * every();
            return start > last ? 0 : (last - start) / every() + 1;
        }

        /** The same task ending on its last time no later than day `to`: nothing falls on the days after it. */
        public Task until(int to) {
            int end = fromDay + Math.max(0, to - fromDay) / every() * every();
            return new Task(kind, title, time, durationMinutes, fromDay, end, quantity, unit, type, reviewLevel, evidence,
                    feedTypeId, medicationId, everyDays);
        }

        /** The same task over the days from..to, ending on its last time in them. */
        public Task over(int from, int to) {
            return new Task(kind, title, time, durationMinutes, from, to, quantity, unit, type, reviewLevel, evidence,
                    feedTypeId, medicationId, everyDays).until(to);
        }

        /** The same task with another amount and unit (a dose worked out for one cow). */
        public Task dose(BigDecimal amount, String per) {
            return new Task(kind, title, time, durationMinutes, fromDay, toDay, amount, per, type, reviewLevel, evidence,
                    feedTypeId, medicationId, everyDays);
        }
    }

    /**
     * scope: LOT (a lot method, the default) or CATTLE (a treatment protocol for one sick cow, which then needs its
     * protocol). The scope of a saved template does not change.
     */
    public record TemplateRequest(@NotBlank @Size(max = 150) String name, @NotNull @Min(1) @Max(366) Integer lengthDays,
            @NotNull @Size(max = 12) List<@Valid Phase> phases, @NotNull @Size(max = 500) List<@Valid Task> tasks,
            @Pattern(regexp = "LOT|CATTLE") String scope, @Valid Protocol protocol, @Size(max = 100) String breed) {
        public TemplateRequest(String name, Integer lengthDays, List<Phase> phases, List<Task> tasks) {
            this(name, lengthDays, phases, tasks, null, null, null);
        }

        /** The breed the method is for; blank means any breed. */
        public String breedOrNull() { return breed == null || breed.isBlank() ? null : breed.strip(); }

        public String scopeOrLot() {
            return scope == null ? "LOT" : scope;
        }

        /** The request with each task ending on its last time (what is stored). */
        public TemplateRequest snapped() {
            return new TemplateRequest(name, lengthDays, phases, tasks.stream().map(t -> t.until(t.toDay())).toList(), scope,
                    protocol, breed);
        }
    }

    /**
     * What a treatment protocol treats and how its case is judged: the disease, the report signs it fits (GET
     * /health-signs codes), the day the case is judged (default: its last day), whether the disease spreads (the cow is
     * then isolated), and when to change to a second round or propose culling. A medicine task's unit may be per head
     * ("ml/con") or by weight ("ml/10kg", "ml/100kg"): the dose is worked out from the cow's last weighing when applied.
     */
    public record Protocol(@NotBlank @Size(max = 120) String disease, @Size(max = 12) List<@NotBlank String> signs,
            @Min(1) @Max(366) Integer assessDay, boolean contagious, @Size(max = 500) String escalation) {}

    /** forkedFrom: the method this one was split off from for a lot (a lot's own method), else null. */
    public record Template(UUID id, String name, int lengthDays, List<Phase> phases, List<Task> tasks, long lotCount,
            Instant createdAt, UUID updatedBy, Instant updatedAt, String scope, Protocol protocol, String breed, UUID forkedFrom) {}

    public record PlanRequest(@NotNull UUID templateId, @NotNull LocalDate startDate) {}

    /**
     * A change to a lot's plan over its days fromDay..toDay, today or later (Sửa lặp lại, Thêm việc on the lot's
     * calendar): slot ("HH:MM|title") names the row changed, none adds task as a new row; task is what those days hold
     * from now on, none takes them out. The rest of a changed row keeps its days and step.
     */
    public record PlanEdit(@Size(max = 200) String slot, @Min(1) int fromDay, @Min(1) int toDay, @Valid Task task,
            @Size(max = 150) String newMethodName) {}

    /** A lot's own change to its copy: its length and phases; tasks follow the new length. */
    public record PlanPatch(@NotNull @Min(1) @Max(366) Integer lengthDays, @NotNull @Size(max = 12) List<@Valid Phase> phases) {}

    /**
     * A lot's own copy of a template, taken when applied; day 1 is startDate. ownMethod: the lot already runs on a
     * method of its own (its changes write through to it); newMethodName: the name offered for one when a change first
     * makes the lot differ from its method.
     */
    public record Plan(UUID productionBatchId, UUID templateId, String templateName, int lengthDays, LocalDate startDate,
            List<Phase> phases, List<Task> tasks, UUID appliedBy, Instant appliedAt, boolean ownMethod, String newMethodName) {}

    /**
     * One task of one lot's plan on a date: what it is, its evidence, who it is suggested to (the people of the lot's
     * barns, work split by minutes) and, once handed out, its work task. slot ("HH:MM|title") names it within the day.
     * A vaccine leaves out the lot's cows whose case is open (heldCodes): they get it later as a catch-up dose.
     */
    public record DayItem(UUID productionBatchId, String lotName, int day, int lengthDays, String phase, String slot,
            TaskKind kind, String title, LocalTime time, int durationMinutes, BigDecimal quantity, String unit, String itemName, int heads,
            List<UUID> barnIds, String taskType, String reviewLevel, List<TaskTaxonomy.Evidence> evidence,
            UUID suggestedMembershipId, UUID workTaskId, UUID assignedMembershipId, String status, List<String> heldCodes,
            List<UUID> helperMembershipIds) {}

    public record Day(LocalDate date, List<DayItem> items) {}

    /**
     * A lot's keepers (người phụ trách) from a date: one or two of the farm's field workers, the first the primary. The lot's
     * plan is handed out to them, each item one task for both; earlier keepers keep the days before.
     */
    public record KeepersRequest(@NotEmpty @Size(max = 2) List<@NotNull UUID> membershipIds, @NotNull LocalDate fromDate,
            /** Bàn giao lô #17: work already late and not started stays with its keeper (KEEP, default) or moves (MOVE). */
            @Pattern(regexp = "KEEP|MOVE") String overdue,
            /** The keepers the owner saw when choosing (#27): when the lot's keepers changed meanwhile, 409 KEEPERS_CHANGED. */
            @Size(max = 2) List<@NotNull UUID> basedOn) {
        public KeepersRequest(List<UUID> membershipIds, LocalDate fromDate) { this(membershipIds, fromDate, null, null); }
        public boolean moveOverdue() { return "MOVE".equals(overdue); }
    }

    public record Keeper(UUID membershipId, String role, LocalDate fromDate, LocalDate toDate) {}

    /**
     * One lot handover (bàn giao lô): what became of each of the lot's tasks. moved went to the new keepers, kept stayed
     * (started, late, or given by the owner to someone else), shared only changed who works along, left needs the owner
     * (nobody of the new keepers is free then). A preview has no id and wrote nothing.
     */
    public record Handover(UUID id, int moved, int kept, int shared, int left, List<HandoverItem> items, List<Keeper> keepers) {}

    /** MOVED, SHARED, KEPT_STARTED, KEPT_OVERDUE, KEPT_ASSIGNED or LEFT_BUSY. */
    public record HandoverItem(UUID taskId, String title, LocalDateTime scheduledAt, UUID fromMembershipId, UUID toMembershipId,
            String outcome) {}

    /** Who keeps a running lot now (one worker, one lot): for the owner's keeper picker. */
    public record LotKeeping(UUID membershipId, UUID productionBatchId, String lotName, String role) {}

    /** Hand the lots' plans out to their keepers for these days (already handed or called-off items are left alone). */
    public record HandOutRequest(@NotNull LocalDate from, @Min(1) @Max(14) int days) {}

    public record HandOut(int handedOut, int moved, int leftForOwner) {}

    /**
     * A lot's vaccine dose a cow missed while sick, due from dueFrom (tiêm bù). status is its work task's once handed
     * out (null while waiting to be handed out).
     */
    public record CatchUp(UUID id, UUID cattleId, String cattleCode, String lotName, String barnName, String title,
            String itemName, BigDecimal quantity, String unit, LocalDate missedOn, LocalDate dueFrom, UUID workTaskId,
            UUID assignedMembershipId, String status) {}

    /** Hand out catch-up doses of one vaccine as one task, to one person, at a time. */
    public record CatchUpAssign(@NotEmpty @Size(max = 50) List<@NotNull UUID> ids, @NotNull UUID membershipId,
            @NotNull LocalDateTime at) {}

    public record AssignRequest(@NotNull UUID productionBatchId, @NotNull LocalDate date, @NotBlank @Size(max = 200) String slot,
            @NotNull UUID membershipId) {}
}
