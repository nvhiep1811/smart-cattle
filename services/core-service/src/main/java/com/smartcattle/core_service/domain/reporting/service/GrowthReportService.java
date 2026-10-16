package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.domain.reporting.dto.GrowthReportDto;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class GrowthReportService {
    private final CattleCommandGuard guard;
    private final CattleRepository cattle;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GrowthReportDto report(UUID farm, LocalDate from, LocalDate to, UUID cattleId, int page, int size) {
        guard.authorize(farm, true);
        valid(from != null && to != null && from.isBefore(to) && ChronoUnit.DAYS.between(from, to) <= 366,
                "Report period must be [from,to) and at most 366 days");
        PageResponse.validate(page, size);
        if (cattleId != null) cattle.get(farm, cattleId);
        return new GrowthReportDto(farm, from, to, cattleId, cattle.growthReport(farm, cattleId, from, to, page, size));
    }
}
