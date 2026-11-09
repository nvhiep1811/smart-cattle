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
     * A fixed task at a time of day, every day from fromDay to toDay (one day when they are equal). type is one of
     * the shared task types (GET /task-types); without it the type is read from the title, then the kind. reviewLevel
     * and evidence, when set, replace the type's and go with the task to the work task it becomes. A feed task may name
     * the farm's feed (quantity: kg per head each time) and a medicine task its medicine (its unit per head each
     * time); the stock book then counts them ahead for the lots running the plan.
     */
    public record Task(@NotNull TaskKind kind, @NotBlank @Size(max = 120) String title, @NotNull LocalTime time,
            @NotNull @Min(1) @Max(1440) Integer durationMinutes, @Min(1) int fromDay, @Min(1) int toDay,
            @Positive BigDecimal quantity, @Size(max = 20) String unit, @Size(max = 20) String type,
            String reviewLevel, @Size(max = 12) List<TaskTaxonomy.Evidence> evidence, UUID feedTypeId, UUID medicationId) {
        public Task(TaskKind kind, String title, LocalTime time, Integer durationMinutes, int fromDay, int toDay,
                BigDecimal quantity, String unit) {
            this(kind, title, time, durationMinutes, fromDay, toDay, quantity, unit, null, null, null, null, null);
        }
    }

    /**
     * scope: LOT (a lot method, the default) or CATTLE (a treatment protocol for one sick cow, which then needs its
     * protocol). The scope of a saved template does not change.
     */
    public record TemplateRequest(@NotBlank @Size(max = 150) String name, @NotNull @Min(1) @Max(366) Integer lengthDays,
            @NotNull @Size(max = 12) List<@Valid Phase> phases, @NotNull @Size(max = 500) List<@Valid Task> tasks,
            @Pattern(regexp = "LOT|CATTLE") String scope, @Valid Protocol protocol) {
        public TemplateRequest(String name, Integer lengthDays, List<Phase> phases, List<Task> tasks) {
            this(name, lengthDays, phases, tasks, null, null);
        }

        public String scopeOrLot() {
            return scope == null ? "LOT" : scope;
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

    public record Template(UUID id, String name, int lengthDays, List<Phase> phases, List<Task> tasks, long lotCount,
            Instant createdAt, UUID updatedBy, Instant updatedAt, String scope, Protocol protocol) {}

    public record PlanRequest(@NotNull UUID templateId, @NotNull LocalDate startDate) {}

    /** A lot's own change to its copy: its length and phases; tasks follow the new length. */
    public record PlanPatch(@NotNull @Min(1) @Max(366) Integer lengthDays, @NotNull @Size(max = 12) List<@Valid Phase> phases) {}

    /** A lot's own copy of a template, taken when applied; day 1 is startDate. */
    public record Plan(UUID productionBatchId, UUID templateId, String templateName, int lengthDays, LocalDate startDate,
            List<Phase> phases, List<Task> tasks, UUID appliedBy, Instant appliedAt) {}

    /**
     * One task of one lot's plan on a date: what it is, its evidence, who it is suggested to (the people of the lot's
     * barns, work split by minutes) and, once handed out, its work task. slot ("HH:MM|title") names it within the day.
     * A vaccine leaves out the lot's cows whose case is open (heldCodes): they get it later as a catch-up dose.
     */
    public record DayItem(UUID productionBatchId, String lotName, int day, int lengthDays, String phase, String slot,
            TaskKind kind, String title, LocalTime time, int durationMinutes, BigDecimal quantity, String unit, String itemName, int heads,
            List<UUID> barnIds, String taskType, String reviewLevel, List<TaskTaxonomy.Evidence> evidence,
            UUID suggestedMembershipId, UUID workTaskId, UUID assignedMembershipId, String status, List<String> heldCodes) {}

    public record Day(LocalDate date, List<DayItem> items) {}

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
