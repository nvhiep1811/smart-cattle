package com.smartcattle.core_service.domain.auth.api;

import com.smartcattle.core_service.domain.auth.entity.User;
import java.util.Optional;
import java.util.UUID;

/** Identity operations inside Farm's authorized transaction; User is an internal JPA association, never an HTTP result. */
public interface AuthWorkerAccounts {
    boolean usernameExists(String username);
    boolean emailExists(String email);
    User createInvited(String username, String email, String displayName);
    void validateInvitationPassword(String password);
    Optional<User> lock(UUID userId);
    void activateInvited(User user, String password);
}
