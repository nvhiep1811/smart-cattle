package com.smartcattle.core_service.domain.catalog.dto;

import jakarta.validation.constraints.*;
import java.time.*;
import java.util.UUID;

public final class CatalogDtos {
    private CatalogDtos() { }
    public enum BarnStatus { ACTIVE, INACTIVE }
    public enum BatchStatus { ACTIVE, COMPLETED }
    public record CreateBarnRequest(@NotBlank @Size(max=150) String name, @NotNull @Min(0) Integer capacity,
            BarnStatus status, @Size(max=1000) String description) { }
    public record UpdateBarnRequest(@Size(min=1,max=150) String name, @Min(0) Integer capacity,
            BarnStatus status, @Size(max=1000) String description) { }
    public record CreateBatchRequest(@NotBlank @Size(max=150) String name, @NotNull LocalDate startDate,
            LocalDate expectedEndDate, BatchStatus status, @Size(max=1000) String note) { }
    public record UpdateBatchRequest(@Size(min=1,max=150) String name, LocalDate startDate,
            LocalDate expectedEndDate, BatchStatus status, @Size(max=1000) String note) { }
    public record BarnResponse(UUID id, UUID farmId, String name, int capacity, BarnStatus status,
            String description, long occupancy, Instant createdAt, Instant updatedAt) { }
    public record BatchResponse(UUID id, UUID farmId, String name, LocalDate startDate,
            LocalDate expectedEndDate, BatchStatus status, String note, Instant createdAt, Instant updatedAt) { }
}
