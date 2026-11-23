package com.smartcattle.core_service.domain.operations.intake;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Tủ hồ sơ của lô: an intake's purchase papers, each a named document of photographed pages. */
public final class LotDocumentDtos {
    private LotDocumentDtos() { }

    /** A paper kept whole: its name, its kind, its pages (scanned photos uploaded for the intake) in order. */
    public record CreateRequest(@NotBlank @Size(max = 120) String name,
            @NotNull @Pattern(regexp = "INVOICE|CONTRACT|QUARANTINE|OTHER") String kind,
            @NotNull @Size(min = 1, max = LotDocumentService.PAGES) List<@NotNull UUID> attachmentIds) { }

    /** Pages forgotten, put after the others. */
    public record PagesRequest(@NotNull @Size(min = 1, max = LotDocumentService.PAGES) List<@NotNull UUID> attachmentIds) { }

    public record RenameRequest(@NotBlank @Size(max = 120) String name) { }

    /**
     * A paper: kind INVOICE (hoá đơn), CONTRACT (hợp đồng), QUARANTINE (giấy kiểm dịch), OTHER. lotId: the lot whose
     * papers it is, once the intake is accepted (null before). pages: in order, each read at its downloadPath.
     */
    public record Document(UUID id, String name, String kind, UUID intakeTaskId, UUID lotId, String createdBy,
            Instant createdAt, List<Page> pages) { }

    public record Page(UUID attachmentId, int position, String downloadPath) { }
}
