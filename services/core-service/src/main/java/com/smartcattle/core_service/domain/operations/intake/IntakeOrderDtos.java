package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.domain.operations.acceptance.ReadingsTriage;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.DraftPaper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** An intake (nhập bò) given as a work task, one line per ear tag. */
public final class IntakeOrderDtos {
    private IntakeOrderDtos() { }

    /** A new active barn opened in the same step when the selected empty barns cannot hold all the cows. */
    public record NewBarn(@NotBlank @Size(max = 150) String name, @NotNull @Min(1) @Max(1000) Integer capacity) { }

    /**
     * The owner's intake: the breed and its care method; the cows coming in, one line each: those that get a free tag of
     * the stock (earTagCodes, held for them), those that arrive wearing a tag whose number is known (ownTagCodes, new to the
     * farm) and those arriving with a tag read off them on arrival (ownTagsUnknown), 1 to 50 cows in all; the barn they go
     * into (its lot, or a new lot when it stands empty), about how old they are, where they come from and what one costs
     * (required, 0 for cows given free: each cow's purchase price, counted in the lot's profit), and who receives them when
     * (a second person shares the task).
     */
    public record CreateRequest(@NotBlank @Size(max = 100) String breed, UUID careTemplateId,
            @NotNull @Min(0) @Max(240) Integer ageMonths,
            @Size(max = 50) List<@NotBlank @Size(max = 80) String> earTagCodes,
            @Size(max = 50) List<@NotBlank @Size(max = 80) @Pattern(regexp = "\\s*[A-Za-z0-9][A-Za-z0-9-]*\\s*") String> ownTagCodes,
            @Min(0) @Max(50) Integer ownTagsUnknown, @NotNull UUID barnId,
            @Size(max = 200) String source,
            @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal pricePerHead, @Pattern(regexp = "MALE|FEMALE") String sex,
            @NotNull LocalDateTime scheduledAt, @NotNull LocalDateTime busyUntil, LocalDateTime dueAt,
            @NotNull UUID assignedMembershipId, @Size(max = 1) List<@NotNull UUID> helperMembershipIds, @Size(max = 500) String note,
            /** More empty barns when barnId cannot hold them all: the cows fill barnId first, then these in order; one lot. */
            @Size(max = 4) List<@NotNull UUID> moreBarnIds,
            /** Optional new barn opened in the same transaction, filled after barnId and moreBarnIds. */
            @Valid NewBarn newBarn,
            /** Optional draft id and purchase papers uploaded before creating the intake order. */
            UUID documentDraftId,
            @Size(max = LotDocumentService.DOCUMENTS) List<@NotNull @Valid DraftPaper> documents) { }

    /**
     * What the people doing the intake record for one cow: its weight and temperature, healthy or the signs it shows
     * (codes of GET /health-signs, and up to five the list lacks, typed), and its barn: the order's, or an isolation barn
     * for a cow that is not well (omitted: the order's).
     */
    public record LineRecord(
            @NotNull @DecimalMin(value = "20") @DecimalMax(value = "2000") @Digits(integer = 4, fraction = 2) BigDecimal weightKg,
            @NotNull @DecimalMin(value = "30") @DecimalMax(value = "45") @Digits(integer = 2, fraction = 1) BigDecimal temperature,
            @NotNull Boolean healthy, @Size(max = 12) List<@NotBlank String> signs,
            @Size(max = 5) List<@NotBlank @Size(max = 60) String> otherSigns, UUID barnId) { }

    /**
     * One skin photo of a cow, of its set of five at most. AI: scanned by the model, with the image's label (LSD or
     * HEALTHY, not a diagnosis; HEALTHY rules out no other disease), the model's confidence in the image (0–100, not a
     * probability of disease), whether the result needs a look, and the reasons the comment is built from
     * (LOW_CONFIDENCE, LOW_RESOLUTION, BLUR_SUSPECTED, …, SUSPECTED_LSD, OTHER_DISEASES_NOT_EXCLUDED). PHOTO: a plain photo
     * kept as taken (label, confidence and needsReview null, no reasons).
     */
    public record Scan(UUID id, String kind, String label, BigDecimal confidence, Boolean needsReview, List<String> reasons,
            LocalDateTime takenAt, String angle, String side, BigDecimal pinX, BigDecimal pinY) { }

    /**
     * The tag of a cow the owner left to arrive with its own: the number read off it (ON_COW, new to the farm) or a free
     * tag of the stock given to it (STOCK).
     */
    /** Where on the cow a close-up the AI suspects was taken: a side photo (LEFT, FRONT, RIGHT, REAR), at x, y (0..1). */
    public record Place(@NotBlank String side, @NotNull BigDecimal pinX, @NotNull BigDecimal pinY) { }

    public record TagChoice(@NotNull @Pattern(regexp = "STOCK|ON_COW") String source,
            @NotBlank @Size(max = 80) @Pattern(regexp = "\\s*[A-Za-z0-9][A-Za-z0-9-]*\\s*") String code) { }

    /**
     * One cow of the intake: its tag and where the tag comes from (STOCK: a tag of the stock held for it; ON_COW: the tag
     * it arrives with, earTagCode null until read off it; tagOpen: the people receiving it set it), and what was recorded
     * for it (weight, temperature, condition, barn, skin photos).
     */
    public record Line(int position, String earTagCode, String tagSource, boolean tagOpen, BigDecimal weightKg, BigDecimal temperature, Boolean healthy,
            List<String> signs, List<String> otherSigns, UUID barnId, String barnName, boolean isolation,
            LocalDateTime recordedAt, UUID recordedBy, String recordedByName, UUID cattleId, List<Scan> scans,
            List<ReadingsTriage.Signal> signals) { }

    /** What the cow shows as the worker types, judged by the server with the cow's AI scans (no weight before intake). */
    public record TriageRequest(@DecimalMin(value = "30") @DecimalMax(value = "45") @Digits(integer = 2, fraction = 1) BigDecimal temperature,
            @Size(max = 12) List<@NotBlank String> signs, @Size(max = 5) List<@NotBlank @Size(max = 60) String> otherSigns) { }

    /** A barn a cow of the intake may go into: the order's, or an isolation barn, with its free places. */
    public record BarnOption(UUID id, String name, boolean isolation, int free) { }

    /**
     * The intake with its lines. lotId/lotName: the running lot of the order's barn the cows join; null with
     * newLotName when the barn stands empty and accepting the intake starts that lot.
     */
    public record Order(UUID id, UUID workTaskId, String breed, UUID careTemplateId, String careTemplateName, UUID barnId,
            String barnName, UUID lotId, String lotName, String newLotName, Integer ageMonths, String source, BigDecimal pricePerHead,
            String sex, String note, Instant createdAt, List<BarnOption> barns, List<Line> lines) { }

    /** How a cow came into the herd: what was recorded for it at its intake, with its skin scans. */
    public record CattleIntake(UUID cattleId, UUID workTaskId, LocalDate entryDate, String breed, BigDecimal weightKg,
            BigDecimal temperature, Boolean healthy, List<String> signs, List<String> otherSigns, String barnName,
            LocalDateTime recordedAt, String recordedByName, List<Scan> scans) { }

    /** One cow entered directly by the owner from the seller's sheet. */
    public record SelfCow(@NotNull @Pattern(regexp = "STOCK|ON_COW") String tagSource,
            @NotBlank @Size(max = 80) @Pattern(regexp = "\\s*[A-Za-z0-9][A-Za-z0-9-]*\\s*") String earTagCode,
            @NotNull @DecimalMin("30") @DecimalMax("1500") @Digits(integer = 4, fraction = 2) BigDecimal weightKg,
            @DecimalMin("30") @DecimalMax("45") @Digits(integer = 2, fraction = 1) BigDecimal temperature,
            Boolean healthy, @Size(max = 12) List<@NotBlank String> signs,
            @Size(max = 5) List<@NotBlank @Size(max = 60) String> otherSigns, UUID isolationBarnId) { }

    /** Owner self-intake: cows join the herd and open a new lot in one transaction, with no work task or review step. */
    public record SelfIntakeRequest(@NotBlank @Size(max = 100) String breed, UUID careTemplateId,
            @NotNull @Min(0) @Max(240) Integer ageMonths, @Pattern(regexp = "MALE|FEMALE") String sex,
            @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal pricePerHead, @Size(max = 200) String source,
            @NotNull UUID barnId, @Size(max = 4) List<@NotNull UUID> moreBarnIds, @Valid NewBarn newBarn,
            @Size(max = 2) List<@NotNull UUID> keeperMembershipIds,
            @NotNull @Size(min = 1, max = 50) List<@NotNull @Valid SelfCow> cows,
            UUID documentDraftId,
            @Size(max = LotDocumentService.DOCUMENTS) List<@NotNull @Valid DraftPaper> documents) { }

    /** Outcome of owner self-intake: the order, the new lot, and counts of cows still waiting for temperature or condition. */
    public record SelfIntakeResult(UUID orderId, UUID lotId, String lotName, int cows, List<String> barnNames,
            int withoutTemperature, int withoutCondition) { }
}
