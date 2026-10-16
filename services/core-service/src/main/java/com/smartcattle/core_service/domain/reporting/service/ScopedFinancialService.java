package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.domain.reporting.repository.ScopedFinancialRepository;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static com.smartcattle.core_service.domain.reporting.dto.ScopedFinancialDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class ScopedFinancialService {
    private final CattleCommandGuard guard;
    private final ScopedFinancialRepository repo;
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Report report(UUID farm,Scope scope,UUID id,LocalDate from,LocalDate to) {
        guard.authorize(farm,true);
        valid(scope!=null&&id!=null&&from!=null&&to!=null&&from.isBefore(to)&&ChronoUnit.DAYS.between(from,to)<=366,
                "Report requires a scope and [from,to) period of at most 366 days");
        return repo.report(farm,scope,id,from,to);
    }
}
