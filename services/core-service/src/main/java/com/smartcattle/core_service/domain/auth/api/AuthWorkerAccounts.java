package com.smartcattle.core_service.domain.auth.api;

import com.smartcattle.core_service.domain.auth.entity.User;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Identity operations inside Farm's authorized transaction; User is an internal JPA association, never an HTTP result. */
public interface AuthWorkerAccounts {
    boolean usernameExists(String username);
    boolean emailExists(String email);
    User createInvited(String username, String email, String displayName);
    void validateInvitationPassword(String password);
    Optional<User> lock(UUID userId);
    void activateInvited(User user, String password);
    /** Called only after the invitation service validates a consumed EMAIL capability for this account. */
    void confirmInvitedMailbox(User user);
    Optional<InvitationTarget> invitationTarget(String email, String username);
    Map<UUID, User> lockParticipants(List<UUID> userIds);

    record InvitationTarget(UUID userId, String email) {
        @Override public String toString() { return "InvitationTarget[redacted]"; }
    }
}
