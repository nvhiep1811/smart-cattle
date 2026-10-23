package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.api.AuthRegistrationAccounts;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerAccounts;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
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
        return users.saveAndFlush(User.builder().username(username).email(email)
                .password(encodedPassword).displayName(displayName).enabled(false).emailVerified(false).build());
    }

    @Override
    public User createVerified(String username, String email, String passwordHash, String displayName) {
        return users.saveAndFlush(User.builder().username(username).email(email)
                .password(passwordHash).displayName(displayName).emailVerified(true).enabled(true).build());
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
}
