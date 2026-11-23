package com.smartcattle.core_service.domain.operations.healthcase;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Sổ bệnh: a cow's health case, what happened in it, and the owner's decision on it. */
public final class HealthCaseDtos {
    private HealthCaseDtos() {}

    /**
     * One case in the book. status: SUSPECTED (reported, waiting for the owner until decideBy), MONITORING, TREATING,
     * REVIEW (treatment over, the owner judges), CLOSED with outcome RECOVERED, NOT_SICK, DIED or CULLED (null for
     * cases closed before the book existed). Local business date-times; withdrawalUntil blocks selling the cow.
     * awaiting: readings showing a sign of illness wait on it (awaitingTaskId the latest); taking the case up accepts
     * them, unless the worker held one (awaitingHeld), answered on the readings.
     */
    public record CaseSummary(UUID id, UUID cattleId, String cattleCode, String barnName, boolean isolated, String lotName,
            String status, String outcome, String severity, String source, String diagnosis, LocalDateTime openedAt,
            LocalDateTime decideBy, LocalDateTime lastAt, BigDecimal lastTemperature, String lastSymptoms, int reports,
            int treatments, LocalDate withdrawalUntil, int relapseCount, LocalDateTime closedAt, String closeNote,
            long version, boolean contagious, boolean separatedInPlace, String planName, LocalDate planStart,
            Integer planLength, Integer assessDay, UUID homeBarnId, String homeBarnName, UUID returnTaskId,
            String returnStatus, LocalDateTime returnAt, String returnAssignee, String returnReview, UUID cullTaskId,
            String cullStatus, LocalDateTime cullAt, String cullAssignee, String cullReview, boolean exited,
            boolean awaiting, UUID awaitingTaskId, boolean awaitingHeld) {}

    /** Hand out culling a case closed as culled: who does it and when. */
    public record CullRequest(@NotNull LocalDateTime at, @NotNull UUID membershipId) {}

    /** Apply a treatment protocol (a CATTLE care template) to the case from startDate; the case is then treated. */
    public record PlanRequest(@NotNull UUID templateId, @NotNull LocalDate startDate, @NotNull Long expectedVersion) {}

    /**
     * One task of the case's plan on a date: what, when, the dose worked out for this cow, and once handed out its work
     * task (status, who). slot ("HH:MM|title") names it within the day.
     */
    public record PlanItem(String slot, int day, int lengthDays, String title, String type, java.time.LocalTime time,
            int durationMinutes, BigDecimal quantity, String unit, String medicationName, UUID workTaskId,
            UUID assignedMembershipId, String assigneeName, String status) {}

    public record AssignRequest(@NotNull LocalDate date, @NotBlank @Size(max = 200) String slot, @NotNull UUID membershipId) {}

    /** Walk a recovered cow back from isolation: into which barn (its lot's when it has one), when, by whom. */
    public record ReturnRequest(@NotNull UUID toBarnId, @NotNull LocalDateTime at, @NotNull UUID membershipId) {}

    /**
     * One task of a treated cow's plan on a date, for the day's work board: the cow and its case, the dose, what to
     * hand in and who to give it to (a person of the cow's barn free at that time); once handed out, its work task.
     */
    public record WorkItem(UUID caseId, UUID cattleId, String cattleCode, String barnName, boolean isolated, boolean contagious,
            String severity, String planName, int day, int lengthDays, String slot, String title, String type,
            java.time.LocalTime time, int durationMinutes, BigDecimal quantity, String unit, String medicationName,
            String reviewLevel, List<com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Evidence> evidence,
            UUID suggestedMembershipId, UUID workTaskId, UUID assignedMembershipId, String status) {}

    /**
     * What the field app shows on a cow: its open case (status, severity, contagious, isolated or separated where it
     * stands), or only withdrawalUntil when a closed case still keeps it from sale.
     */
    public record CowState(UUID cattleId, UUID caseId, String status, String severity, boolean contagious, boolean isolated,
            boolean separatedInPlace, LocalDate withdrawalUntil, String homeBarnName, String outcome) {}

    /**
     * One line of the case's log, oldest first. kind: REPORT (a health record: symptoms, temperature, severity),
     * TREATMENT (drug, dosage), or an event (OPENED, REOPENED, WATCH, TREAT, REVIEW, RECOVERED, NOT_SICK, DIED,
     * CULLED, DIAGNOSIS). by is who did it, as the farm names them. A REPORT names its record and how many photos the
     * reporter bound to it (GET /health-records/{recordId}/photos).
     */
    public record Entry(LocalDateTime at, String kind, String title, String detail, BigDecimal temperature, String severity,
            String by, UUID recordId, int photos) {}

    /** readings: the case's "Cập nhật thông số" work, newest first (GET /work-tasks/{id}/readings reads each). */
    public record CaseDetail(CaseSummary summary, List<Entry> log, List<UUID> readings) {}

    /** An older case that looked like this one: how much (0–100) and why, with how it was diagnosed and ended. */
    public record Similar(UUID id, UUID cattleId, String cattleCode, String status, String outcome, String diagnosis,
            LocalDateTime openedAt, int percent, List<String> reasons) {}

    /**
     * The most alike older cases of the farm, best first, and the diagnosis most of them were given (null when none
     * was). A reference for the owner, never a diagnosis.
     */
    public record SimilarCases(List<Similar> cases, String commonDiagnosis, int commonCount) {}

    /**
     * The owner moves a case. action: WATCH, TREAT, NOT_SICK, RECOVERED, CULL. A reason is required to close it as
     * not sick or culled; a diagnosis may be set with any action.
     */
    public record DecisionRequest(@NotBlank @Pattern(regexp = "WATCH|TREAT|NOT_SICK|RECOVERED|CULL") String action,
            @Size(max = 1000) String note, @Size(max = 200) String diagnosis, @NotNull Long expectedVersion) {}
}
