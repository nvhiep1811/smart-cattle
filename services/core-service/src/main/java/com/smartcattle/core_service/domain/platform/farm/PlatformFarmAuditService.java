package com.smartcattle.core_service.domain.platform.farm;

import com.smartcattle.core_service.common.paging.PageResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformFarmAuditService {
    private final PlatformFarmAuditRepository audit;
    private final PlatformFarmRepository farms;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<PlatformFarmAuditView> list(UUID farmId, int page, int size) {
        PageResponse.validate(page, size);
        farms.find(farmId).orElseThrow(PlatformFarmNotFoundException::new);
        return PageResponse.of(audit.list(farmId, size, (long) page * size), page, size, audit.count(farmId));
    }
}
