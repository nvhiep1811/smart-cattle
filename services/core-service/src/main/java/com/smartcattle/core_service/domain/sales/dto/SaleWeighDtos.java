package com.smartcattle.core_service.domain.sales.dto;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;
import java.util.UUID;

/** Phiếu xuất bán: a sale plan's weighing handed to a worker, cow by cow on the field app. */
public final class SaleWeighDtos {
    private SaleWeighDtos() {}

    /** Who weighs and from when (local business time). */
    public record WeighRequest(@NotNull UUID membershipId, @NotNull LocalDateTime at) {}

    /** The weighing task of a plan: its status as work (PLANNED, IN_PROGRESS, COMPLETED, CANCELLED). */
    public record WeighTask(UUID salePlanId, UUID workTaskId, String status, UUID assignedMembershipId, LocalDateTime scheduledAt) {}
}
