package com.smartcattle.core_service.domain.catalog.dto;

import jakarta.validation.constraints.*;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.UUID;

public final class CatalogDtos {
    private CatalogDtos() { }
    public enum BarnStatus { ACTIVE, INACTIVE }
    /** What the barn houses; drives the suggested area per head. */
    public enum BarnPurpose { FATTENING, YOUNG_STOCK, WEANED_CALF, BREEDING, PRE_SALE, ISOLATION, OTHER }
    /** GROUP: cattle move freely, capacity is entered. TIE_STALL / PEN: capacity is rowCount × slotsPerRow. */
    public enum BarnLayoutType { GROUP, TIE_STALL, PEN }
    /**
     * Barn setup, replaced as a whole when sent. lengthM and widthM go together. GROUP has no rows or slots;
     * TIE_STALL and PEN need both. Barns created without it are GROUP with no size.
     */
    public record BarnLayout(BarnPurpose purpose, @NotNull BarnLayoutType layoutType,
            @DecimalMin(value="0", inclusive=false) @DecimalMax("9999.99") @Digits(integer=4, fraction=2) BigDecimal lengthM,
            @DecimalMin(value="0", inclusive=false) @DecimalMax("9999.99") @Digits(integer=4, fraction=2) BigDecimal widthM,
            @Min(1) @Max(20) Integer rowCount, @Min(1) @Max(200) Integer slotsPerRow) {
        public static final BarnLayout GROUP_DEFAULT = new BarnLayout(null, BarnLayoutType.GROUP, null, null, null, null);
    }
    public record AreaNorm(BarnPurpose purpose, BigDecimal areaPerHeadM2) { }
    public enum BatchStatus { ACTIVE, COMPLETED }
    /** capacity is required for GROUP housing and derived (or checked) for TIE_STALL and PEN. */
    public record CreateBarnRequest(@NotBlank @Size(max=150) String name, @Min(0) Integer capacity,
            BarnStatus status, @Size(max=1000) String description, @Valid BarnLayout layout) {
        public CreateBarnRequest(String name, Integer capacity, BarnStatus status, String description) {
            this(name, capacity, status, description, null);
        }
    }
    public record UpdateBarnRequest(@Size(min=1,max=150) String name, @Min(0) Integer capacity,
            BarnStatus status, @Size(max=1000) String description, @Valid BarnLayout layout) {
        public UpdateBarnRequest(String name, Integer capacity, BarnStatus status, String description) {
            this(name, capacity, status, description, null);
        }
    }
    /** barnId places the lot: one running lot per barn, and it holds every animal there. */
    public record CreateBatchRequest(@NotBlank @Size(max=150) String name, @NotNull LocalDate startDate,
            LocalDate expectedEndDate, BatchStatus status, @Size(max=1000) String note, UUID barnId) {
        public CreateBatchRequest(String name, LocalDate startDate, LocalDate expectedEndDate, BatchStatus status, String note) {
            this(name, startDate, expectedEndDate, status, note, null);
        }
    }
    public record UpdateBatchRequest(@Size(min=1,max=150) String name, LocalDate startDate,
            LocalDate expectedEndDate, BatchStatus status, @Size(max=1000) String note, UUID barnId) {
        public UpdateBatchRequest(String name, LocalDate startDate, LocalDate expectedEndDate, BatchStatus status, String note) {
            this(name, startDate, expectedEndDate, status, note, null);
        }
    }
    public record BarnResponse(UUID id, UUID farmId, String name, int capacity, BarnStatus status,
            String description, long occupancy, Instant createdAt, Instant updatedAt, BarnLayout layout,
            UUID lotId, boolean intakePending) {
        public BarnResponse(UUID id, UUID farmId, String name, int capacity, BarnStatus status,
                String description, long occupancy, Instant createdAt, Instant updatedAt, BarnLayout layout) {
            this(id, farmId, name, capacity, status, description, occupancy, createdAt, updatedAt, layout, null, false);
        }

        public BarnResponse(UUID id, UUID farmId, String name, int capacity, BarnStatus status,
                String description, long occupancy, Instant createdAt, Instant updatedAt) {
            this(id, farmId, name, capacity, status, description, occupancy, createdAt, updatedAt, BarnLayout.GROUP_DEFAULT);
        }
    }
    public record BatchResponse(UUID id, UUID farmId, String name, LocalDate startDate,
            LocalDate expectedEndDate, BatchStatus status, String note, Instant createdAt, Instant updatedAt, UUID barnId,
            /** Every barn the running lot stands in, its first barn (barnId) first; one barn holds one running lot. */
            List<UUID> barnIds) {
        public BatchResponse {
            barnIds = barnIds == null ? (barnId == null ? List.of() : List.of(barnId)) : List.copyOf(barnIds);
        }
        public BatchResponse(UUID id, UUID farmId, String name, LocalDate startDate,
                LocalDate expectedEndDate, BatchStatus status, String note, Instant createdAt, Instant updatedAt, UUID barnId) {
            this(id, farmId, name, startDate, expectedEndDate, status, note, createdAt, updatedAt, barnId, null);
        }
        public BatchResponse(UUID id, UUID farmId, String name, LocalDate startDate,
                LocalDate expectedEndDate, BatchStatus status, String note, Instant createdAt, Instant updatedAt) {
            this(id, farmId, name, startDate, expectedEndDate, status, note, createdAt, updatedAt, null);
        }
    }
}
