package com.smartcattle.core_service.domain.cattle.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The ear-tag stock (kho thẻ tai). */
public final class EarTagDtos {
    private EarTagDtos() { }

    /**
     * Tags bought in; a code already in the stock is left as it is. A code is letters, digits and dashes, starting with a
     * letter or digit; it is stored in capitals.
     */
    public record AddRequest(@NotEmpty @Size(max = 500)
            List<@NotBlank @Size(max = 80) @Pattern(regexp = "\\s*[A-Za-z0-9][A-Za-z0-9-]*\\s*") String> codes) { }

    public record Added(int added) { }

    public record LostRequest(@Size(max = 300) String note) { }

    /** A tag that fell off or broke on a cow still in the herd. */
    public record FellRequest(@Size(max = 300) String note) { }

    /**
     * One tag, its status read from the herd: FREE (bought in, not handed out); ISSUING (held by an intake still to be
     * accepted, intakeStep WAITING before its cow is recorded, RECORDED once recorded, REVIEW while the handed-in intake
     * waits for the owner); ON_CATTLE (a cow in the herd wears it); NEEDS_REPLACEMENT (it fell off or broke on a cow still
     * in the herd, to be put back with the same number); LEFT (its cow was sold or died: the tag went with it and is never
     * handed out again); LOST (a tag of the stock lost or broken before any cow wore it). The cow, its barn and lot when one
     * wears or wore it; for a tag held by an intake its task and title, and what was recorded for its cow.
     */
    public record Tag(UUID id, String code, String status, String intakeStep, UUID cattleId, String barnName, String lotName,
            Instant createdAt, Instant lostAt, String lostNote, Instant fellAt, String fellNote, UUID intakeTaskId,
            String intakeTitle, BigDecimal weightKg, Boolean healthy) { }

    /** The tags (all, or of one status) and how many there are of each status. */
    public record Stock(List<Tag> items, Map<String, Integer> counts) { }
}
