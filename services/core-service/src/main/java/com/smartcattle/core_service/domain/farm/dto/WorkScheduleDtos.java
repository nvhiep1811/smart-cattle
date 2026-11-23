package com.smartcattle.core_service.domain.farm.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** The farm's working day for field staff, in farm-local time; a shift does not cross midnight. */
public final class WorkScheduleDtos {
    private WorkScheduleDtos() { }

    public record Break(@NotNull LocalTime startsAt, @NotNull LocalTime endsAt) { }

    /** Full replace: breaks left out are removed. */
    public record ScheduleRequest(@NotNull LocalTime startsAt, @NotNull LocalTime endsAt,
                                  @NotNull @Size(max = 4) List<@Valid @NotNull Break> breaks) { }

    public record WorkSchedule(LocalTime startsAt, LocalTime endsAt, List<Break> breaks,
                               UUID updatedBy, Instant updatedAt) { }
}
