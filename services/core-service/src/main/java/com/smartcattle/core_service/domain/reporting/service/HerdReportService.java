package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.domain.reporting.repository.HerdReportRepository;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.reporting.dto.HerdReportDtos.Report;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class HerdReportService {
    private final CattleCommandGuard guard;
    private final HerdReportRepository reports;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(UUID farm) {
        guard.authorize(farm, true);
        return reports.snapshot(farm);
    }
}
