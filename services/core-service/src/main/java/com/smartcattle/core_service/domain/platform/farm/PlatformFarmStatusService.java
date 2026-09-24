package com.smartcattle.core_service.domain.platform.farm;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformFarmStatusService {
    private static final Set<String> ALLOWED = Set.of("ACTIVE", "SUSPENDED");
    private final PlatformFarmStatusRepository statuses;
    private final PlatformFarmRepository farms;

    @Transactional
    public PlatformFarmView change(UUID id, ChangeFarmStatusRequest request) {
        if (request == null || request.status() == null || !ALLOWED.contains(request.status())
                || request.expectedVersion() == null || request.expectedVersion() < 0
                || request.reason() == null || request.reason().isBlank() || request.reason().length() > 500) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication.getPrincipal() instanceof User actor) || !actor.isEnabled()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var before = statuses.lock(id);
        if (before.version() != request.expectedVersion()) {
            throw new AppException(ErrorCode.CONFLICT, "Farm was changed by another request");
        }
        if (!ALLOWED.contains(before.status()) || before.status().equals(request.status())) {
            throw new AppException(ErrorCode.CONFLICT, "Farm status transition is not allowed");
        }
        statuses.updateAndAudit(id, before, request.status(), request.reason().strip(), actor.getId());
        return farms.find(id).orElseThrow(PlatformFarmNotFoundException::new);
    }
}
