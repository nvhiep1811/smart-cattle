package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.phone.PhoneNumbers;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthRegistrationAccounts;
import com.smartcattle.core_service.domain.auth.api.RegistrationEmailThrottle;
import com.smartcattle.core_service.domain.auth.api.VerifiedAccountSessions;
import com.smartcattle.core_service.domain.farm.dto.OnboardingPendingResponse;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionEnrollment;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRegistrationDraftRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRepository;
import com.smartcattle.core_service.domain.geo.policy.CountryCodePolicy;
import com.smartcattle.core_service.domain.geo.service.ProvinceService;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import com.smartcattle.core_service.integration.email.RequestLanguage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FarmEmailVerificationService {
    private static final Duration TOKEN_TTL = Duration.ofHours(24);
    private static final Duration DRAFT_TTL = Duration.ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Version of the Terms and Privacy Policy shown on the signup form; bump when either changes. */
    static final String TERMS_VERSION = "2026-11-08";

    private final FarmRegistrationDraftRepository drafts;
    private final AuthRegistrationAccounts accounts;
    private final FarmRepository farms;
    private final FarmMembershipRepository memberships;
    private final FarmSubscriptionEnrollment subscriptions;
    private final CountryCodePolicy countries;
    private final ProvinceService provinces;
    private final VerifiedAccountSessions sessions;
    private final EmailOutboxService outbox;
    private final EmailProperties email;
    private final RegistrationEmailThrottle throttle;

    @Transactional
    public OnboardingPendingResponse register(OnboardingRequest request) {
        Instant now = Instant.now();
        String username = request.username().trim();
        String address = request.address() == null ? null : request.address().trim();
        String emailAddress = normalizeEmail(request.email());
        if (!username.matches("[A-Za-z0-9_.-]{3,50}") || request.farmName() == null
                || request.farmName().isBlank()) throw new AppException(ErrorCode.INVALID_INPUT);
        if (!Boolean.TRUE.equals(request.acceptedTerms()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Terms must be accepted");
        String countryCode = countries.requireKnown(request.countryCode() == null ? "VN" : request.countryCode());
        FarmRegistrationDraftRepository.Profile profile = new FarmRegistrationDraftRepository.Profile(
                phone(request.phone(), countryCode),
                request.herdSize() == null ? null : request.herdSize().name(), TERMS_VERSION, now);
        String provinceCode = provinces.requireKnown(request.provinceCode());
        if (provinceCode != null && !"VN".equals(countryCode))
            throw new AppException(ErrorCode.INVALID_INPUT, "Province requires country VN");
        throttle.requireAllowed(emailAddress);
        // Existing clients may send a password. Never retain it. The legacy column is NOT NULL.
        String passwordHash = "!";
        if (accounts.usernameExists(username) || accounts.emailExists(emailAddress))
            return OnboardingPendingResponse.emailVerificationRequired();
        String origin = requirePublicOrigin();
        String token = token();
        UUID id = UUID.randomUUID();
        String emailKey = emailKey(username);
        FarmRegistrationDraftRepository.Draft draft = new FarmRegistrationDraftRepository.Draft(id,
                username, emailAddress, passwordHash,
                request.displayName() == null ? username : request.displayName().trim(),
                request.farmName().trim(), address, countryCode, provinceCode, hash(token),
                now.plus(TOKEN_TTL), now.plus(DRAFT_TTL), emailKey, now, profile);
        // An identity collision preserves the pending draft, its capability and outbox; real DB errors still propagate.
        if (drafts.insert(draft)) queueVerification(draft, token, origin);
        return OnboardingPendingResponse.emailVerificationRequired();
    }

    public record Review(String username, String email, String displayName, String farmName, String address,
                         String countryCode, String provinceCode, String phone, String herdSize) { }

    @Transactional
    public Review review(String token) {
        var draft = validDraft(token);
        return new Review(draft.username(), draft.email(), draft.displayName(), draft.farmName(), draft.address(),
                draft.countryCode(), draft.provinceCode(), draft.profile().phone(), draft.profile().herdSize());
    }

    private FarmRegistrationDraftRepository.Draft validDraft(String token) {
        if (token == null || token.isBlank() || token.length() > 256)
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid verification token");
        FarmRegistrationDraftRepository.Draft draft = drafts.lockByTokenHash(hash(token.trim()));
        Instant now = Instant.now();
        if (draft == null || !draft.tokenExpiresAt().isAfter(now) || !draft.expiresAt().isAfter(now))
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid verification token");
        if (accounts.usernameExists(draft.username()) || accounts.emailExists(draft.email()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Registration is no longer available");
        return draft;
    }

    @Transactional
    public AuthResponse confirm(String token, String password, boolean acceptedTerms, boolean persistent) {
        var draft = validDraft(token);
        if (!acceptedTerms) throw new AppException(ErrorCode.INVALID_INPUT);
        Instant now = Instant.now();
        User user = accounts.createVerified(draft.username(), draft.email(), accounts.passwordHash(password), draft.displayName());
        Farm farm = new Farm();
        farm.setName(draft.farmName());
        farm.setAddress(draft.address());
        farm.setCountryCode(draft.countryCode());
        farm.setProvinceCode(draft.provinceCode());
        farms.saveAndFlush(farm);
        FarmMembership membership = new FarmMembership();
        membership.setFarm(farm);
        membership.setUser(user);
        membership.setFarmRole(FarmRole.FARM_OWNER);
        memberships.saveAndFlush(membership);
        drafts.recordProfile(farm.getId(), user.getId(), new FarmRegistrationDraftRepository.Profile(
                draft.profile().phone(), draft.profile().herdSize(), TERMS_VERSION, now), now);
        subscriptions.enroll(farm.getId());
        outbox.cancel(draft.emailKey());
        drafts.delete(draft.id());
        return sessions.issue(user.getId(), persistent);
    }

    @Transactional
    public void resend(String emailAddress) {
        if (emailAddress == null || emailAddress.length() > 150) return;
        String address = normalizeEmail(emailAddress);
        throttle.requireAllowed(address);
        FarmRegistrationDraftRepository.Draft draft = drafts.lockByEmail(address);
        if (draft == null) return;
        Instant now = Instant.now();
        if (!draft.expiresAt().isAfter(now)) {
            outbox.cancel(draft.emailKey());
            drafts.delete(draft.id());
            return;
        }
        String token = token();
        String emailKey = emailKey(draft.username());
        Instant tokenExpiry = now.plus(TOKEN_TTL);
        if (tokenExpiry.isAfter(draft.expiresAt())) tokenExpiry = draft.expiresAt();
        outbox.cancel(draft.emailKey());
        drafts.rotate(draft, hash(token), tokenExpiry, emailKey, now);
        queueVerification(new FarmRegistrationDraftRepository.Draft(draft.id(), draft.username(), draft.email(),
                "!", draft.displayName(), draft.farmName(), draft.address(), draft.countryCode(),
                draft.provinceCode(), hash(token), tokenExpiry, draft.expiresAt(), emailKey, draft.createdAt(),
                draft.profile()),
                token, requirePublicOrigin());
    }

    private void queueVerification(FarmRegistrationDraftRepository.Draft draft, String token, String origin) {
        String url = origin + "/verify-email#token=" + token;
        outbox.enqueue(draft.emailKey(), new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                draft.email(), RequestLanguage.orElse(email.defaultLocale()), Map.of(), Map.of("actionUrl", url),
                draft.tokenExpiresAt()));
    }

    private String requirePublicOrigin() {
        return email.requirePublicWebOrigin();
    }

    private String normalizeEmail(String value) {
        if (value == null || value.isBlank()) throw new AppException(ErrorCode.INVALID_INPUT);
        return value.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Optional; stored as E.164 (PhoneNumbers). Spaces, dots, dashes and brackets are ignored. Any country may send
     * +<code><number>; a Vietnamese farm may also send its local form (0xxx or 84xxx). A +84 number must be a
     * Vietnamese mobile or landline.
     */
    private static String phone(String value, String countryCode) {
        if (value == null || value.isBlank()) return null;
        return PhoneNumbers.e164(value, "VN".equals(countryCode))
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Invalid phone number"));
    }

    private static String emailKey(String username) {
        return "farm-verify:" + username + ":" + UUID.randomUUID();
    }

    private static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }
}
