package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.domain.reporting.repository.FinancialSummaryRepository;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static com.smartcattle.core_service.domain.reporting.dto.FinancialSummaryDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class FinancialSummaryService {
    private final CattleCommandGuard guard;
    private final FinancialSummaryRepository repo;

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Summary summary(UUID farm,LocalDate from,LocalDate to) {
        guard.authorize(farm,true);
        valid(from!=null&&to!=null&&from.isBefore(to)&&ChronoUnit.DAYS.between(from,to)<=366,
                "Report period must be [from,to) and at most 366 days");
        return repo.summary(farm,from,to);
    }
}
