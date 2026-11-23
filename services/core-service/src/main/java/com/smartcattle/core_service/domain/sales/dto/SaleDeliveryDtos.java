package com.smartcattle.core_service.domain.sales.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Readings;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Bán bò · giao bò: a ticket's Cân & giao bò as the owner reviews it (each cow with its full readings and its tạm tính),
 * and the delivery confirmed. Money is only recorded: a tạm tính is the readings' weight times the agreed price.
 */
public final class SaleDeliveryDtos {
    private SaleDeliveryDtos() {}

    /** Whether the cow may be sold at the time it boarded: else why (a withdrawal, a treatment) and until when. */
    public record Clearance(boolean safe, String reasonCode, LocalDateTime clearAt) {}

    /**
     * One cow of the ticket. outcome: SOLD (delivered before), LEFT (not done yet), BOARDED (on the truck), HELD (showing
     * signs, its readings going the usual way), KEPT (kept back, with why), NOT_FOUND. amount is the tạm tính of a boarded
     * cow: its readings' weight × price.
     */
    public record Cow(UUID cattleId, String code, UUID salePlanItemId, String outcome, LocalDateTime boardedAt, String note,
            UUID readingsTaskId, Readings readings, BigDecimal pricePerKg, BigDecimal amount, Clearance clearance) {}

    /** The ticket's delivery as it stands: its run (null when none was handed out) and its cows in order. */
    public record Delivery(UUID salePlanId, String planStatus, long planVersion, String buyer, BigDecimal pricePerKg,
            LocalDateTime pickupAt, UUID workTaskId, String workStatus, String reviewState, LocalDateTime handedInAt,
            boolean buyerLate, List<Cow> cows, int boarded, BigDecimal totalWeightKg, BigDecimal totalAmount) {}

    /** A lot's cow that may go on a ticket, with its clearance at the buyer's time. */
    public record Candidate(UUID cattleId, String code, Clearance clearance) {}

    /** Xác nhận đã giao: keepRest keeps the cows not delivered on the ticket for a later run (else they leave it). */
    public record DeliverRequest(@NotNull @PositiveOrZero Long expectedVersion, Boolean keepRest, @Size(max = 500) String note) {
        @JsonAnySetter public void rejectUnknown(String field, Object value) {
            throw new IllegalArgumentException("Unknown delivery field: " + field);
        }
    }
}
