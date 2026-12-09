package com.smartcattle.core_service.domain.operations.intake;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Tủ hồ sơ của lô: an intake's purchase/sale papers, each a named document of images or PDFs. */
public final class LotDocumentDtos {
    private LotDocumentDtos() { }

    /** A paper kept whole: its name, its kind, its pages (uploaded for the intake) in order. */
    public record CreateRequest(@NotBlank @Size(max = 120) String name,
            @NotNull @Pattern(regexp = "INVOICE|CONTRACT|QUARANTINE|OTHER") String kind,
            @NotNull @Size(min = 1, max = LotDocumentService.PAGES) List<@NotNull UUID> attachmentIds) { }

    /** A paper attached by an owner from a LOT_DOCUMENT_CREATE draft (during self-intake or assigned intake). */
    public record DraftPaper(@NotBlank @Size(max = 120) String name,
            @NotNull @Pattern(regexp = "INVOICE|CONTRACT|QUARANTINE|OTHER") String kind,
            @NotNull @Size(min = 1, max = LotDocumentService.PAGES) List<@NotNull UUID> attachmentIds) { }

    /** Owner adding a paper directly into an existing lot's cabinet (/production-batches/{lot}/documents). */
    public record LotCreateRequest(@NotNull UUID draftId,
            @NotBlank @Size(max = 120) String name,
            @NotNull @Pattern(regexp = "INVOICE|CONTRACT|QUARANTINE|OTHER") String kind,
            @NotNull @Size(min = 1, max = LotDocumentService.PAGES) List<@NotNull UUID> attachmentIds) { }

    /** Pages forgotten, put after the others. */
    public record PagesRequest(@NotNull @Size(min = 1, max = LotDocumentService.PAGES) List<@NotNull UUID> attachmentIds) { }

    public record RenameRequest(@NotBlank @Size(max = 120) String name) { }

    /**
     * A paper: kind INVOICE (hoá đơn), CONTRACT (hợp đồng), QUARANTINE (giấy kiểm dịch), OTHER.
     * intakeTaskId is null for owner self-intake or papers added directly to a lot; intakeOrderId links to the intake
     * order when present; lotId is set once the paper belongs to a lot.
     */
    public record Document(UUID id, String name, String kind, UUID intakeTaskId, UUID lotId, String createdBy,
            Instant createdAt, List<Page> pages, UUID intakeOrderId) { }

    public record Page(UUID attachmentId, int position, String downloadPath, String fileName, String mediaType) { }
}
