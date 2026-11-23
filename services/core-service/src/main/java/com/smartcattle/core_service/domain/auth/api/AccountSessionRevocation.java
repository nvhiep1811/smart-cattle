package com.smartcattle.core_service.domain.auth.api;

import com.smartcattle.core_service.domain.auth.entity.User;

/** Ends every session of an account inside the caller's transaction; the user signs in again with their password. */
public interface AccountSessionRevocation {
    void revokeAll(User user);
}
