package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.domain.reporting.repository.FinancialDetailRepository;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static com.smartcattle.core_service.domain.reporting.dto.FinancialDetailDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class FinancialDetailService {
    private final CattleCommandGuard guard;
    private final FinancialDetailRepository repo;

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Expenses expenses(UUID farm,LocalDate from,LocalDate to,int page,int size) {
        authorizeAndValidate(farm,from,to,page,size);
        return repo.expenses(farm,from,to,page,size);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Sales sales(UUID farm,LocalDate from,LocalDate to,int page,int size) {
        authorizeAndValidate(farm,from,to,page,size);
        return repo.sales(farm,from,to,page,size);
    }
    private void authorizeAndValidate(UUID farm,LocalDate from,LocalDate to,int page,int size) {
        guard.authorize(farm,true);
        valid(from!=null&&to!=null&&from.isBefore(to)&&ChronoUnit.DAYS.between(from,to)<=366,
                "Report period must be [from,to) and at most 366 days");
        PageResponse.validate(page,size);
    }
}
