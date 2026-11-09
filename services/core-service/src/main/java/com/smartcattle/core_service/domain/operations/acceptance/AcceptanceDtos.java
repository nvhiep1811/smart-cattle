package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Evidence;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class AcceptanceDtos {
    private AcceptanceDtos() {}

    /** One evidence item turned in: its place in the task's evidence list and its value. */
    public record Submitted(@NotNull @Min(0) Integer index, @NotNull Object value) {}

    /**
     * A task's type, how it is reviewed, the evidence it needs and what is in so far; requiredDone of
     * requiredTotal counts the items that are not optional.
     */
    /**
     * planDate: the day of a lot's or a case's plan the task was handed out for (left undone, it is missed on that day,
     * not moved to another); null for work given on its own.
     */
    public record Spec(UUID workTaskId, String taskType, String reviewLevel, List<Evidence> evidence,
            List<Submitted> submitted, UUID submittedBy, Instant submittedAt, int requiredDone, int requiredTotal,
            Review review, java.math.BigDecimal rationBags, java.time.LocalDate planDate) {
        /** A feeding handed out from a lot's plan: its ration in bags (by half a bag), so the worker knows it. */
        public Spec withRation(java.math.BigDecimal bags) {
            return new Spec(workTaskId, taskType, reviewLevel, evidence, submitted, submittedBy, submittedAt, requiredDone,
                    requiredTotal, review, bags, planDate);
        }
    }

    /** Handing work in; a feeding poured off its ration needs a reason. */
    public record HandInRequest(@Size(max = 500) String note) {}

    /**
     * Where the owner's review stands: OPEN (still being done), SUBMITTED (handed in, evidence locked), RETURNED
     * (sent back with the owner's note, maybe a new due time) or ACCEPTED. handedInAt is the local business time the
     * assignee handed it in; an accepted task completes at that time.
     */
    public record Review(String state, UUID handedInBy, LocalDateTime handedInAt, String decision, String decisionNote,
            UUID decidedBy, Instant decidedAt, LocalDateTime redoDueAt, String blockedReason, String blockedNote,
            Instant blockedAt) {}

    /** Scanned photos (1–5, attachment ids) for one photo step. */
    public record PhotoRequest(@NotNull @Min(0) Integer index, @NotEmpty @Size(max = 5) List<@NotNull UUID> attachmentIds) {}

    /** The photos bound to one step, with the attachment module's summaries (state, download path). */
    public record StepPhotos(int index, List<com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary> files) {}

    /** The assignee cannot do the work: why, and a short note for the owner. */
    public record BlockedRequest(@NotNull @Pattern(regexp = "MISSING_SUPPLY|NO_CATTLE|EQUIPMENT|OTHER") String reason,
            @Size(max = 500) String note) {}

    /** Owner: ACCEPT, ACCEPT_ANYWAY (despite warnings, note required) or RETURN (note required, optional new due time). */
    public record ReviewRequest(@NotNull @Pattern(regexp = "ACCEPT|ACCEPT_ANYWAY|RETURN") String decision,
            @Size(max = 500) String note, LocalDateTime redoDueAt) {}

    /** One hand-in or decision, oldest first; HAND_IN keeps the evidence as it was handed in. */
    public record ReviewEvent(String event, UUID actorId, String note, List<Submitted> submitted, Instant at) {}

    /** A task in the owner's review queue: the work, who did it, its spec and its review history. */
    public record ReviewItem(UUID workTaskId, String title, UUID assignedMembershipId, String assigneeName,
            LocalDateTime scheduledAt, LocalDateTime dueAt, LocalDateTime startedAt, String status, Spec spec,
            List<ReviewEvent> events, List<Check> checks, boolean suspect) {}

    /**
     * One thing the server checked when the work was handed in (owner only; the worker never sees them).
     * key: BAGS, RATION, PHOTO_REUSE, PACE, RANDOM; result: PASS, WARN or FAIL; detail: a line for the owner.
     */
    public record Check(String key, String result, String detail) {}

    /** Owner: the task's type; review level and evidence default to the type's. */
    public record SpecRequest(@NotBlank String taskType, String reviewLevel, @Size(max = 12) List<@Valid Evidence> evidence) {}

    /**
     * Work the worker already did on their own (no task was given): its type, when it ended and how long it took, the
     * typed evidence; photos are bound afterwards like any task's, then it is handed in.
     */
    public record SelfReportRequest(@NotBlank String taskType, @Size(max = 200) String title, @Size(max = 500) String note,
            @NotNull java.time.LocalDateTime doneAt, @NotNull @Min(5) @jakarta.validation.constraints.Max(480) Integer durationMinutes,
            @Size(max = 12) List<@Valid Submitted> items, @Size(max = 500) List<@NotNull UUID> cattleIds) {}

    /** The cows a task covers, in the order they are gone through (owner). */
    public record TargetsRequest(@NotEmpty @Size(max = 500) List<@NotNull UUID> cattleIds) {}

    /** One cow's result: values by evidence index, or why it was skipped. */
    public record TargetRecord(@Size(max = 12) List<@Valid Submitted> items,
            @Pattern(regexp = "NOT_FOUND|SICK|OTHER") String skipped) {}

    /** A cow of the task with what was recorded, its last weight (else its intake weight) and last temperature. */
    public record Target(UUID cattleId, String code, int position, List<Submitted> results, String skipped,
            java.time.LocalDateTime doneAt, java.math.BigDecimal lastWeightKg, java.math.BigDecimal lastTemperature) {}

    public record EvidenceRequest(@NotEmpty @Size(max = 12) List<@Valid Submitted> items) {}
}
