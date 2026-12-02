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
import java.util.Map;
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
            Review review, java.math.BigDecimal rationBags, java.time.LocalDate planDate, UUID toBarnId,
            List<UUID> helperMembershipIds, UUID medicationId) {
        /** A feeding handed out from a lot's plan: its ration in bags (by half a bag), so the worker knows it. */
        public Spec withRation(java.math.BigDecimal bags) {
            return new Spec(workTaskId, taskType, reviewLevel, evidence, submitted, submittedBy, submittedAt, requiredDone,
                    requiredTotal, review, bags, planDate, toBarnId, helperMembershipIds, medicationId);
        }
    }

    /** Handing work in; a feeding poured off its ration needs a reason. */
    public record HandInRequest(@Size(max = 500) String note,
            /** When the worker pressed Nộp, by the phone's clock (kept while offline); corrected by X-Device-Time. */
            Instant doneAt) {
        public HandInRequest(String note) { this(note, null); }
    }

    /**
     * Where the owner's review stands: OPEN (still being done), SUBMITTED (handed in, evidence locked), RETURNED
     * (sent back with the owner's note, maybe a new due time) or ACCEPTED. handedInAt is the local business time the
     * server received the hand-in; doneAt when the work was done (the worker's press of Nộp, corrected for the phone's
     * clock, else the receipt time — doneAtSource DEVICE or SERVER). An accepted task completes at doneAt.
     */
    public record Review(String state, UUID handedInBy, LocalDateTime handedInAt, String decision, String decisionNote,
            UUID decidedBy, Instant decidedAt, LocalDateTime redoDueAt, String blockedReason, String blockedNote,
            Instant blockedAt, String lateExcuseReason, String lateExcuseNote, LocalDateTime doneAt, String doneAtSource) {
        /** When the work was done: doneAt, else (rows from before it was kept) the hand-in time. */
        public LocalDateTime workDoneAt() { return doneAt != null ? doneAt : handedInAt; }
    }

    /**
     * Where a task belongs, for the day's lists: the work it is a cow's part of (a readings ticket of a run done cow by
     * cow), and its lot (the lot plan's, the sale ticket's, the one lot of its cows, or its cow's).
     */
    public record WorkLink(UUID workTaskId, UUID partOfTaskId, UUID lotId, String taskType) {}

    /** Scanned photos (1–5, attachment ids) for one photo step. */
    public record PhotoRequest(@NotNull @Min(0) Integer index, @NotEmpty @Size(max = 5) List<@NotNull UUID> attachmentIds,
            /** When the photos were taken, by the phone's clock; corrected by X-Device-Time. */
            Instant takenAt) {
        public PhotoRequest(Integer index, List<UUID> attachmentIds) { this(index, attachmentIds, null); }
    }

    /** One cow's photos, taken now, for work each cow is photographed for (Tắm, Cắt móng). */
    public record CowPhotoRequest(@NotEmpty @Size(max = 3) List<@NotNull UUID> attachmentIds) {}

    /**
     * The photos bound to one step, with the attachment module's summaries (state, download path); cows: each photo of
     * work done cow by cow (tắm, cắt móng) to the ear tag of its cow.
     */
    public record StepPhotos(int index, List<com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary> files,
            Map<UUID, String> cows) {}

    /** The assignee cannot do the work: why, and a short note for the owner. */
    public record BlockedRequest(@NotNull @Pattern(regexp = "MISSING_SUPPLY|NO_CATTLE|EQUIPMENT|OTHER") String reason,
            @Size(max = 500) String note) {}

    /** Owner: excuses a work's lateness (storm, calving, emergency, earlier work ran long); another reason is written. */
    public record LateExcuseRequest(@NotNull @Pattern(regexp = "WEATHER|CALVING|EMERGENCY|EARLIER_WORK|OTHER") String reason,
            @Size(max = 300) String note) {}

    /** Owner: ACCEPT, ACCEPT_ANYWAY (despite warnings, note required) or RETURN (note required, optional new due time). */
    public record ReviewRequest(@NotNull @Pattern(regexp = "ACCEPT|ACCEPT_ANYWAY|RETURN") String decision,
            @Size(max = 500) String note, LocalDateTime redoDueAt) {}

    /** One hand-in or decision, oldest first; HAND_IN keeps the evidence as it was handed in. */
    public record ReviewEvent(String event, UUID actorId, String note, List<Submitted> submitted, Instant at) {}

    /** A hand-in or decision as stored, with who made it by name (null for the system's own acceptance). */
    public record HistoryRow(String event, String actorName, String note, List<Submitted> submitted, Instant at) {}

    /**
     * One line of a task's history as the people on it read it: the event, which hand-in it belongs to (the first, the
     * second…), who and when, their words, and for a hand-in what was handed in then.
     */
    public record HistoryEntry(String event, int attempt, String actorName, String note, List<Submitted> submitted, Instant at) {}

    /** A task in the owner's review queue: the work, who did it, its spec and its review history. */
    public record ReviewItem(UUID workTaskId, String title, UUID assignedMembershipId, String assigneeName,
            LocalDateTime scheduledAt, LocalDateTime dueAt, LocalDateTime startedAt, String status, Spec spec,
            List<ReviewEvent> events, List<Check> checks, boolean suspect, String description) {
        public ReviewItem(UUID workTaskId, String title, UUID assignedMembershipId, String assigneeName,
                LocalDateTime scheduledAt, LocalDateTime dueAt, LocalDateTime startedAt, String status, Spec spec,
                List<ReviewEvent> events, List<Check> checks, boolean suspect) {
            this(workTaskId, title, assignedMembershipId, assigneeName, scheduledAt, dueAt, startedAt, status, spec,
                    events, checks, suspect, null);
        }
    }

    /**
     * One thing the server checked when the work was handed in (owner only; the worker never sees them).
     * key: RATION, PHOTO_REUSE, RANDOM, SICK, WATCH; result: PASS, WARN or FAIL; detail: a line for the owner.
     */
    public record Check(String key, String result, String detail) {}

    /** Owner: the task's type; review level and evidence default to the type's. */
    /** medicationId: Tiêm phòng / Tẩy giun given on their own name the drug, so the cows' withdrawal is known when sold. */
    public record SpecRequest(@NotBlank String taskType, String reviewLevel, @Size(max = 12) List<@Valid Evidence> evidence,
            UUID toBarnId, UUID medicationId) {}

    /**
     * A cow walked to another barn by work that waits for the owner: the worker's app shows it in the new barn, the
     * herd record keeps it in the old one until the owner accepts; a refusal leaves it where it was.
     */
    public record PendingMove(UUID workTaskId, UUID cattleId, String cattleCode, UUID fromBarnId, String fromBarnName,
            UUID toBarnId, String toBarnName, LocalDateTime handedInAt, String handedInBy) {}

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
    /**
     * One cow of work done cow by cow: its values, or why it was skipped (with a note on a Cập nhật thông số or Kiểm tra
     * đàn), or Ổn on a Kiểm tra đàn. A cow showing signs gets its Cập nhật thông số instead (ReadingsRequest.forTaskId).
     */
    public record TargetRecord(@Size(max = 12) List<@Valid Submitted> items,
            @Pattern(regexp = "NOT_FOUND|SICK|OTHER") String skipped, Boolean ok, @Size(max = 300) String note) {}

    /** A cow of the task with what was recorded, its last weight (else its intake weight), last temperature and barn now. */
    public record Target(UUID cattleId, String code, int position, List<Submitted> results, String skipped,
            java.time.LocalDateTime doneAt, java.math.BigDecimal lastWeightKg, java.math.BigDecimal lastTemperature,
            UUID barnId, String barnName, boolean ok, UUID readingsTaskId, String note,
            /** A sale run: when the cow went on the truck (its readings were fine), else null. */
            java.time.LocalDateTime boardedAt) {}

    public record EvidenceRequest(@NotEmpty @Size(max = 12) List<@Valid Submitted> items) {}

    /**
     * "Cập nhật thông số": a full check of one cow by a worker on their own, with its skin set (SkinSet): sidePhotoIds
     * the photos of its four sides sent before (POST /work-tasks/readings/side-photos), closeUps its two AI scans of the
     * skin up close, each pinned on the photo of its side (a triage reads the scans taken so far, pins not needed yet).
     * taskId the returned readings work, or the re-check given, this is for (none for new work). Urgent readings need a
     * choice: SEND (the cow is separated and its case opened now) or HOLD (with a reason, for the owner to decide).
     * photos is 1 when the photo of where the cow was separated still comes: the work then waits for it on its photo
     * step and is handed in after. healthy is the worker's Khoẻ: true, with no signs, or left out (the server sets not
     * healthy from the signs).
     */
    public record ReadingsRequest(@NotNull UUID cattleId,
            @jakarta.validation.constraints.DecimalMin("35") @jakarta.validation.constraints.DecimalMax("42")
            @jakarta.validation.constraints.Digits(integer = 2, fraction = 1) java.math.BigDecimal temperature,
            @jakarta.validation.constraints.DecimalMin(value = "0", inclusive = false) @jakarta.validation.constraints.DecimalMax("1999")
            @jakarta.validation.constraints.Digits(integer = 4, fraction = 2) java.math.BigDecimal weightKg,
            @Size(max = 20) List<@NotBlank String> signs, @Size(max = 10) List<@NotBlank @Size(max = 80) String> otherSigns,
            @Size(max = 500) String note, UUID taskId,
            @Size(max = 2) List<@Valid @NotNull CloseUp> closeUps,
            @Size(max = 4) List<@NotNull UUID> sidePhotoIds,
            @Pattern(regexp = "SEND|HOLD") String choice,
            @Size(max = 500) String reason,
            @Min(0) @jakarta.validation.constraints.Max(1) Integer photos,
            @Valid ReadingsSeparation separation,
            Boolean healthy,
            /** The work done cow by cow this check is part of (Cập nhật thông số of some cows or a lot, Kiểm tra đàn). */
            UUID forTaskId) {}

    /** An AI scan of the cow's skin up close and where it was taken: on the photo of side, at pinX, pinY (0..1). */
    public record CloseUp(@NotNull UUID previewId, String side, java.math.BigDecimal pinX, java.math.BigDecimal pinY) {}

    /** A photo of one side of the cow (LEFT, FRONT, RIGHT, REAR), for a "Cập nhật thông số". */
    public record SidePhoto(UUID id, UUID cattleId, String angle, LocalDateTime takenAt) {}

    /**
     * A cow's last full check in its record: its newest accepted readings (READINGS), else the intake it came in by
     * (INTAKE); when, what was measured and its skin set, the sides in order then the AI close-ups.
     */
    public record LastCheck(String source, LocalDateTime at, java.math.BigDecimal temperature, java.math.BigDecimal weightKg,
            List<Shot> shots,
            /** Tình trạng of that check: healthy, else showing signs (null when it was not said). */
            Boolean healthy) {}

    /** One photo of a skin set: SIDE (angle LEFT/FRONT/RIGHT/REAR) or AI (what it read, how sure); its image at imagePath. */
    public record Shot(String kind, String angle, String label, java.math.BigDecimal confidence, String imagePath) {}

    /**
     * Where the worker separated a cow before sending its urgent readings: MOVED into toBarnId (an isolation barn with
     * room, or an empty barn) or IN_PLACE, kept apart where it stands.
     */
    public record ReadingsSeparation(@NotBlank @Pattern(regexp = "MOVED|IN_PLACE") String mode, UUID toBarnId) {}

    /** What the server makes of readings before they are sent: urgent or not, and the signals behind it. */
    public record ReadingsTriageResult(String urgency, List<ReadingsTriage.Signal> signals) {}

    /**
     * Readings handed in, as the owner reviews them: the cow's weight before them, the signs worded, the scan if any.
     * state: PENDING (with the owner), ACCEPTED (in the record) or REJECTED.
     */
    /**
     * urgency NORMAL or URGENT with the signals the server saw; choice SEND or HOLD (urgent only) and the worker's reason
     * for holding. scans is every scan handed in (scan the worst of them). A re-check names the work it settles and,
     * once accepted, what it found (SICK or HEALTHY); work that was re-checked names its re-check. healthy: true Khoẻ,
     * false showing signs, null not assessed.
     */
    public record Readings(UUID cattleId, String cattleCode, java.math.BigDecimal temperature, java.math.BigDecimal weightKg,
            java.math.BigDecimal lastWeightKg, Boolean healthy, List<String> signs, List<String> signLabels, List<String> otherSigns,
            String note, LocalDateTime measuredAt, String state, SkinScan scan,
            String urgency, List<ReadingsTriage.Signal> signals, String choice, String reason, List<SkinScan> scans,
            UUID recheckOf, UUID recheckTaskId, String recheckOutcome, Separated separated, List<SidePhoto> sides) {}

    /** Where urgent readings sent at once took the cow: MOVED into barnName, or IN_PLACE; null when it stayed put. */
    public record Separated(String mode, String barnName) {}

    /** A worker's points for a month: the total and every line, newest first. */
    public record MemberPoints(UUID membershipId, String name, int total, List<PointLine> lines) {}

    /** One line of the points book: why, for which work and cow, on which day; a reversal names the line it undoes. */
    public record PointLine(UUID id, String kind, int points, String reason, UUID workTaskId, String taskTitle,
            String cattleCode, java.time.LocalDate day, Instant at, UUID reversesId,
            LocalDateTime dueAt, LocalDateTime handedInAt, String taskStatus, String taskDescription) {}

    /** The scan handed in with a Quét da AI work: state PENDING (with the owner), ACCEPTED (in the record) or REJECTED. */
    /** side, pinX, pinY: where the scan was taken, pinned on the photo of that side; null for scans before sets. */
    public record SkinScan(UUID id, UUID cattleId, String cattleCode, String label, String diseaseName,
            java.math.BigDecimal confidence, Instant analyzedAt, String state, String side, java.math.BigDecimal pinX,
            java.math.BigDecimal pinY) {}
}
