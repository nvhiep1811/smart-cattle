package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto;
import com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentHistoryDto.Status;
import com.smartcattle.core_service.domain.subscription.repository.PaymentHistoryRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PaymentHistoryService {
    private final FarmBillingAccess access;
    private final PaymentHistoryRepository repository;

    @Transactional(readOnly = true)
    public PageResponse<PaymentHistoryDto> list(UUID farm, int page, int size, Instant from, Instant to,
            Status status, Kind kind) {
        UUID payer = access.require(farm);
        PageResponse.validate(page, size);
        if (from != null && to != null && !from.isBefore(to)) throw new AppException(ErrorCode.INVALID_INPUT);
        return repository.list(farm, payer, page, size, from, to, status, kind);
    }
}
