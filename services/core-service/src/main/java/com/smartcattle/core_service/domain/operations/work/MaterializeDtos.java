package com.smartcattle.core_service.domain.operations.work;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

public final class MaterializeDtos {
    private MaterializeDtos() {}
    public record MaterializeRequest(@NotNull LocalDate from,@NotNull LocalDate to) {}
    public record MaterializeResponse(LocalDate from,LocalDate to,int matchedSchedules,int matchedOccurrences,int createdTasks) {}
}
