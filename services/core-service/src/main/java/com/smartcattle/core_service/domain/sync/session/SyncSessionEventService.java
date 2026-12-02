package com.smartcattle.core_service.domain.sync.session;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Authorizes SSE subscriptions inside a short read-only transaction so no DB connection is held
 * while the long-lived SseEmitter stream remains open.
 */
@Service
@RequiredArgsConstructor
class SyncSessionEventService {
    private final TenantAccessPolicy access;

    @Transactional(readOnly = true)
    UUID authorize(UUID farmId) {
        var member = access.require(farmId, false);
        if (member.getUser().getPlatformRole() == PlatformRole.SUPER_ADMIN) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return member.getUser().getId();
    }
}
