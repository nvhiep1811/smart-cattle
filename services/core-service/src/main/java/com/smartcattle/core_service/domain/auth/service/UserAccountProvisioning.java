package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.api.AuthRegistrationAccounts;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerAccounts;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.repository.MailboxProofRepository;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.UUID;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Account/password persistence only; callers retain farm authority, quota and invitation-token policy. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class UserAccountProvisioning implements AuthWorkerAccounts, AuthRegistrationAccounts {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final UserRepository users;
    private final PasswordService passwords;
    private final MailboxProofRepository mailboxProofs;
    private final EntityManager entities;

    @Override
    public boolean usernameExists(String username) { return users.existsByUsername(username); }

    @Override
    public boolean emailExists(String email) { return users.existsByEmail(email); }

    @Override
    public String passwordHash(String password) { return passwords.encode(password); }

    @Override
    public void validateInvitationPassword(String password) { passwords.validateNewPassword(password); }

    @Override
    public User createInvited(String username, String email, String displayName) {
        byte[] placeholder = new byte[32];
        RANDOM.nextBytes(placeholder);
        String encodedPassword = passwords.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(placeholder));
        User user = users.saveAndFlush(User.builder().username(username).email(email)
                .password(encodedPassword).displayName(displayName).enabled(false).emailVerified(false).build());
        mailboxProofs.recordOrigin(user.getId(), "WORKER_INVITATION");
        return user;
    }

    @Override
    public User createVerified(String username, String email, String passwordHash, String displayName) {
        User user = users.saveAndFlush(User.builder().username(username).email(email)
                .password(passwordHash).displayName(displayName).emailVerified(true).enabled(true).build());
        mailboxProofs.recordOrigin(user.getId(), "REGISTRATION");
        mailboxProofs.record(user.getId(), AccountVerificationTokens.email(email), "REGISTRATION");
        return user;
    }

    @Override
    public Optional<User> lock(UUID userId) { return users.findByIdForUpdate(userId); }

    @Override
    public void activateInvited(User user, String password) {
        user.setPassword(passwords.encode(password));
        user.setEnabled(true);
        user.setEmailVerified(true);
        users.saveAndFlush(user);
    }

    @Override
    public void confirmInvitedMailbox(User user) {
        mailboxProofs.record(user.getId(), AccountVerificationTokens.email(user.getEmail()), "WORKER_EMAIL");
    }

    @Override
    public Optional<InvitationTarget> invitationTarget(String email, String username) {
        return (email != null ? users.findByEmail(email) : users.findByUsername(username))
                .filter(user -> user.isEnabled() && user.isEmailVerified() && user.getPlatformRole() == null)
                .map(user -> new InvitationTarget(user.getId(), user.getEmail()));
    }

    @Override
    public Map<UUID, User> lockParticipants(List<UUID> userIds) {
        Map<UUID, User> locked = new LinkedHashMap<>();
        userIds.stream().distinct().sorted().forEach(id -> users.findById(id).ifPresent(user -> {
            // Resolve a cached login generation and acquire the row lock in the same read.
            entities.refresh(user, LockModeType.PESSIMISTIC_WRITE);
            locked.put(id, user);
        }));
        return Map.copyOf(locked);
    }
}
