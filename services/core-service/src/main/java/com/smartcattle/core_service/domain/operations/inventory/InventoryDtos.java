package com.smartcattle.core_service.domain.operations.inventory;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class InventoryDtos {
    private InventoryDtos() {}
    public enum ItemKind { FEED, MEDICATION }
    public enum Movement { RECEIPT, ISSUE, LOSS }
    public enum ConsumerScope { LOT, BARN }

    /** One stock movement in the item's own unit; only a receipt carries a unit price. */
    public record MovementRequest(@NotNull ItemKind kind, @NotNull UUID itemId, @NotNull Movement movement,
            @NotNull @Positive @Digits(integer = 11, fraction = 3) BigDecimal quantity,
            @PositiveOrZero @Digits(integer = 14, fraction = 2) BigDecimal unitPrice,
            @NotNull @PastOrPresent LocalDateTime occurredAt, @Size(max = 1000) String note) {}

    public record MovementRecord(UUID id, ItemKind kind, UUID itemId, Movement movement, BigDecimal quantity,
            BigDecimal unitPrice, LocalDateTime occurredAt, String note, UUID createdBy, Instant createdAt) {}

    /**
     * A lot or barn whose daily feeding plans draw on the item, and how much a day. A lot's care plan also says how
     * that is made up: on its next day of use (today or later) perHead a head (doseUnit, e.g. "kg/con"), over times
     * tasks, for heads animals; need is what the lot still uses to its plan's end. A barn schedule leaves them null.
     */
    public record Consumer(ConsumerScope scope, UUID id, String name, BigDecimal dailyQuantity, Integer heads,
            BigDecimal perHead, Integer times, String doseUnit, LocalDate nextUseOn, BigDecimal need, LocalDate lastUseOn) {
        public Consumer(ConsumerScope scope, UUID id, String name, BigDecimal dailyQuantity) {
            this(scope, id, name, dailyQuantity, null, null, null, null, null, null, null);
        }
    }

    /**
     * One item a plan about to be put on a lot draws on: what this lot needs of it, the stock, what is short across
     * every plan and schedule, the day the stock no longer covers the day's use, how many of the plan's days are
     * covered, and whether it is already short on the plan's first day (which stops the plan from being put on).
     */
    public record SupplyLine(ItemKind kind, UUID itemId, String name, String unit, BigDecimal kgPerUnit, BigDecimal need,
            BigDecimal onHand, BigDecimal toBuy, LocalDate runsOutOn, int coveredDays, boolean blocking) {}

    /** The stock check of a plan for a lot: from its first day (today at the earliest) for `days` days. */
    public record SupplyCheck(LocalDate firstDay, int days, int heads, boolean blocked, List<SupplyLine> items) {}

    public record LastReceipt(LocalDateTime occurredAt, BigDecimal quantity) {}

    /**
     * An item's stock. onHand is null until the item's first movement; dailyUse is today's use by daily feeding
     * schedules and lots' care plans; runsOutOn is the first day the stock no longer covers the day's use; planNeed is
     * what the plans still use to their last day and toBuy what is short of it together with the daily schedules up
     * to that day (both null when no plan uses it); nextUseOn is the first day from today a plan uses it.
     */
    public record StockItem(ItemKind kind, UUID itemId, String name, String unit, BigDecimal kgPerUnit,
            BigDecimal referencePrice, BigDecimal onHand, BigDecimal dailyUse, LocalDate runsOutOn,
            List<Consumer> consumers, LastReceipt lastReceipt, BigDecimal planNeed, BigDecimal toBuy, LocalDate nextUseOn) {}
}
