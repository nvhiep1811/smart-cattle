package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.api.AuthWorkerPasswordResets;
import com.smartcattle.core_service.domain.auth.entity.User;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Stores worker reset codes in the same single-use, credential-bound Redis capability as emailed reset links. */
@Service
@RequiredArgsConstructor
class WorkerPasswordResetCodes implements AuthWorkerPasswordResets {
    private final PasswordResetRedisService resetTokens;

    @Override
    public void issue(User user, String code, Duration ttl) {
        if (!user.isEnabled()) throw new IllegalStateException("Reset codes are for activated accounts only");
        resetTokens.replaceWorkerResetCode(code, user.getId(), user.getPassword(), ttl);
    }
}
