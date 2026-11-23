package com.smartcattle.core_service.domain.auth.api;

import com.smartcattle.core_service.domain.auth.entity.User;

/** Registration identity operations; Farm still owns verification drafts, eligibility and enrollment. */
public interface AuthRegistrationAccounts {
    boolean usernameExists(String username);
    boolean emailExists(String email);
    String passwordHash(String password);
    User createVerified(String username, String email, String passwordHash, String displayName);
}
