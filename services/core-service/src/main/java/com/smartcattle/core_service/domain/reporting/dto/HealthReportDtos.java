package com.smartcattle.core_service.domain.reporting.dto;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class HealthReportDtos {
    private HealthReportDtos() { }

    public record Report(UUID farmId, LocalDate from, LocalDate to, long observationCount,
                         List<SeverityCount> bySeverity, long treatmentCount, long vaccinationCount,
                         PageResponse<Observation> observations) { }

    public record SeverityCount(Severity severity, long count) { }

    public record Observation(UUID id, UUID cattleId, LocalDateTime observedAt, String symptoms,
                              BigDecimal temperature, Severity severity, String followUp, String note) { }
}
