package com.smartcattle.core_service.domain.platform.audit;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformAuditService {
    private static final Set<String> SOURCES = Set.of(
            "FARM_STATUS", "SERVICE_PLAN", "SUPPORT_TICKET", "USER_STATUS",
            "SUBSCRIPTION_ORDER", "PAYMENT_EVENT", "PAYMENT_APPLIED",
            "SUBSCRIPTION_CHANGE", "SUBSCRIPTION_CHANGE_APPLIED",
            "SUBSCRIPTION_CANCELLATION", "SUBSCRIPTION_CANCELLATION_RESOLVED", "AGENT_ACTION");
    private final PlatformAuditRepository repository;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<PlatformAuditView> list(String source, UUID targetId, UUID actorId, int page, int size) {
        PageResponse.validate(page, size);
        if (source != null && !source.isEmpty() && !SOURCES.contains(source)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return PageResponse.of(repository.list(source, targetId, actorId, size, (long) page * size), page, size,
                repository.count(source, targetId, actorId));
    }
}
