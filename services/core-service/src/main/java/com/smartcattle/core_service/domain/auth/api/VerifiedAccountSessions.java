package com.smartcattle.core_service.domain.auth.api;

import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import java.util.UUID;

/** Issue only after account, membership, enrollment and verification side effects in the existing outer transaction. */
public interface VerifiedAccountSessions {
    AuthResponse issue(UUID verifiedUserId);

    default AuthResponse issue(UUID verifiedUserId, boolean persistent) {
        return issue(verifiedUserId);
    }
}
