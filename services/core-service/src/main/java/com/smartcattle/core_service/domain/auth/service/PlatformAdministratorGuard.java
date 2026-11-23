package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.ApplicationAccountAccess;
import com.smartcattle.core_service.domain.auth.api.PlatformAdministratorAuthority;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class PlatformAdministratorGuard implements PlatformAdministratorAuthority {
    private final ApplicationAccountAccess sessions;
    private final UserRepository users;
    private final EntityManager entities;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID lockCurrentAdministrator() {
        UUID actor = sessions.lockCurrent().userId();
        var account = users.findById(actor).orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        // JWT authentication may have loaded this entity before a domain/account lock wait.
        entities.refresh(account, LockModeType.PESSIMISTIC_WRITE);
        if (!account.isEnabled() || account.getPlatformRole() != PlatformRole.SUPER_ADMIN) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return actor;
    }
}
