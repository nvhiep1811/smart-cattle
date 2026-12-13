package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AccountOnboardingProperties;
import com.smartcattle.core_service.domain.auth.api.AuthRegistrationAccounts;
import com.smartcattle.core_service.domain.auth.api.OwnerRegistrationEnrollment;
import com.smartcattle.core_service.domain.auth.api.VerifiedAccountSessions;
import com.smartcattle.core_service.domain.auth.dto.AccountRegistrationDtos.Confirm;
import com.smartcattle.core_service.domain.auth.dto.AccountRegistrationDtos.Register;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.auth.repository.AccountRegistrationRepository;
import com.smartcattle.core_service.domain.auth.repository.AccountRegistrationRepository.Draft;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import jakarta.validation.Validator;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AccountRegistrationService {
    private static final Duration TOKEN_TTL = Duration.ofHours(24);
    private static final Duration DRAFT_TTL = Duration.ofDays(7);
    private final AccountOnboardingProperties properties;
    private final AccountRegistrationRepository drafts;
    private final AuthRegistrationAccounts accounts;
    private final OwnerRegistrationEnrollment enrollment;
    private final VerifiedAccountSessions sessions;
    private final AccountEmailRequestThrottle throttle;
    private final EmailOutboxService outbox;
    private final EmailProperties email;
    private final Validator validator;

    @Transactional
    public void register(Register request) {
        requireEnabled();
        if (request == null || !validator.validate(request).isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT);
        String address = AccountVerificationTokens.email(request.email());
        throttle.requireAllowed(address);
        // Do not persist an unverified password. Existing schemas require a non-null draft column.
        String passwordHash = "!";
        if (accounts.usernameExists(request.username()) || accounts.emailExists(address)) return;
        String token = AccountVerificationTokens.issue();
        Instant at = Instant.now();
        Draft draft = new Draft(UUID.randomUUID(), request.username(), address, passwordHash,
                request.displayName() == null ? request.username() : request.displayName().strip(),
                AccountVerificationTokens.hash("account-registration", token), at.plus(TOKEN_TTL), at.plus(DRAFT_TTL),
                "account-verify:" + UUID.randomUUID(), at);
        if (drafts.insert(draft)) enqueue(draft, token);
    }

    @Transactional
    public AuthResponse confirm(Confirm confirmation, boolean persistent) {
        requireEnabled();
        if (confirmation == null || !validator.validate(confirmation).isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT);
        String rawToken = confirmation.token();
        Draft draft = drafts.lockByTokenHash(AccountVerificationTokens.hash("account-registration", rawToken))
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT));
        Instant now = Instant.now();
        if (!draft.tokenExpiresAt().isAfter(now) || !draft.expiresAt().isAfter(now)
                || !draft.username().equals(confirmation.username()) || accounts.usernameExists(draft.username()) || accounts.emailExists(draft.email())) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        try {
            String name = confirmation.displayName() == null ? confirmation.username() : confirmation.displayName().strip();
            var user = accounts.createVerified(confirmation.username(), draft.email(), accounts.passwordHash(confirmation.password()), name);
            enrollment.grantFreeTerm(user.getId());
            outbox.cancel(draft.emailKey());
            drafts.delete(draft.id());
            return sessions.issue(user.getId(), persistent);
        } catch (DataIntegrityViolationException identityConflict) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
    }

    @Transactional
    public void resend(String rawEmail) {
        requireEnabled();
        String address = AccountVerificationTokens.email(rawEmail);
        throttle.requireAllowed(address);
        var pending = drafts.lockByEmail(address);
        if (pending.isEmpty()) return;
        Draft draft = pending.get();
        Instant now = Instant.now();
        if (!draft.expiresAt().isAfter(now)) {
            outbox.cancel(draft.emailKey());
            drafts.delete(draft.id());
            return;
        }
        String token = AccountVerificationTokens.issue();
        Instant expiry = now.plus(TOKEN_TTL).isAfter(draft.expiresAt()) ? draft.expiresAt() : now.plus(TOKEN_TTL);
        String key = "account-verify:" + UUID.randomUUID();
        outbox.cancel(draft.emailKey());
        drafts.rotate(draft.id(), AccountVerificationTokens.hash("account-registration", token), expiry, key);
        enqueue(new Draft(draft.id(), draft.username(), draft.email(), "!", draft.displayName(),
                null, expiry, draft.expiresAt(), key, draft.createdAt()), token);
    }

    @Scheduled(fixedDelayString = "${app.account-onboarding.cleanup-delay:PT1H}")
    @Transactional
    public void cleanupExpired() {
        for (Draft draft : drafts.expired(Instant.now())) {
            outbox.cancel(draft.emailKey());
            drafts.delete(draft.id());
        }
    }

    private void enqueue(Draft draft, String token) {
        outbox.enqueue(draft.emailKey(), new EmailTemplateRequest(EmailTemplate.ACCOUNT_EMAIL_VERIFICATION,
                draft.email(), Locale.forLanguageTag(email.defaultLocale()), Map.of(),
                Map.of("actionUrl", email.requirePublicWebOrigin() + "/verify-account#token=" + token), draft.tokenExpiresAt()));
    }

    private void requireEnabled() {
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
    }
}
