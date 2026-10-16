package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.domain.farm.dto.OnboardingPendingResponse;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.DefaultSubscriptionRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRegistrationDraftRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRepository;
import com.smartcattle.core_service.domain.geo.policy.CountryCodePolicy;
import com.smartcattle.core_service.domain.geo.service.ProvinceService;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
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

    private final FarmRegistrationDraftRepository drafts;
    private final UserRepository users;
    private final FarmRepository farms;
    private final FarmMembershipRepository memberships;
    private final DefaultSubscriptionRepository subscriptions;
    private final CountryCodePolicy countries;
    private final ProvinceService provinces;
    private final PasswordService passwords;
    private final AuthService auth;
    private final EmailOutboxService outbox;
    private final EmailProperties email;

    @Transactional
    public OnboardingPendingResponse register(OnboardingRequest request) {
        Instant now = Instant.now();
        String username = request.username().trim();
        String address = request.address() == null ? null : request.address().trim();
        String emailAddress = normalizeEmail(request.email());
        if (!username.matches("[A-Za-z0-9_.-]{3,50}") || request.farmName() == null
                || request.farmName().isBlank()) throw new AppException(ErrorCode.INVALID_INPUT);
        String countryCode = countries.requireKnown(request.countryCode() == null ? "VN" : request.countryCode());
        String provinceCode = provinces.requireKnown(request.provinceCode());
        if (provinceCode != null && !"VN".equals(countryCode))
            throw new AppException(ErrorCode.INVALID_INPUT, "Province requires country VN");
        if (users.existsByUsername(username)) throw new AppException(ErrorCode.USERNAME_ALREADY_EXISTS);
        if (users.existsByEmail(emailAddress)) throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
        String origin = requirePublicOrigin();
        String token = token();
        UUID id = UUID.randomUUID();
        String emailKey = emailKey(username);
        FarmRegistrationDraftRepository.Draft draft = new FarmRegistrationDraftRepository.Draft(id,
                username, emailAddress, passwords.encode(request.password()),
                request.displayName() == null ? username : request.displayName().trim(),
                request.farmName().trim(), address, countryCode, provinceCode, hash(token),
                now.plus(TOKEN_TTL), now.plus(DRAFT_TTL), emailKey, now);
        try {
            drafts.insert(draft);
        } catch (DataIntegrityViolationException conflict) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Registration is already pending");
        }
        queueVerification(draft, token, origin);
        return OnboardingPendingResponse.emailVerificationRequired();
    }

    @Transactional
    public AuthResponse confirm(String token) {
        if (token == null || token.isBlank() || token.length() > 256)
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid verification token");
        FarmRegistrationDraftRepository.Draft draft = drafts.lockByTokenHash(hash(token.trim()));
        Instant now = Instant.now();
        if (draft == null || !draft.tokenExpiresAt().isAfter(now) || !draft.expiresAt().isAfter(now))
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid verification token");
        if (users.existsByUsername(draft.username()) || users.existsByEmail(draft.email()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Registration is no longer available");
        User user = User.builder().username(draft.username()).email(draft.email())
                .password(draft.passwordHash()).displayName(draft.displayName())
                .emailVerified(true).enabled(true).build();
        user = users.saveAndFlush(user);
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
        subscriptions.enroll(farm.getId());
        outbox.cancel(draft.emailKey());
        drafts.delete(draft.id());
        AuthResponse response = auth.createAuthResponse(user);
        response.setUser(auth.toUserDto(user));
        return response;
    }

    @Transactional
    public void resend(String emailAddress) {
        if (emailAddress == null || emailAddress.length() > 150) return;
        FarmRegistrationDraftRepository.Draft draft = drafts.lockByEmail(normalizeEmail(emailAddress));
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
                draft.passwordHash(), draft.displayName(), draft.farmName(), draft.address(), draft.countryCode(),
                draft.provinceCode(), hash(token), tokenExpiry, draft.expiresAt(), emailKey, draft.createdAt()),
                token, requirePublicOrigin());
    }

    private void queueVerification(FarmRegistrationDraftRepository.Draft draft, String token, String origin) {
        String url = origin + "/verify-email#token=" + token;
        outbox.enqueue(draft.emailKey(), new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                draft.email(), Locale.forLanguageTag(email.defaultLocale()), Map.of(), Map.of("actionUrl", url),
                draft.tokenExpiresAt()));
    }

    private String requirePublicOrigin() {
        String origin = email.publicWebOrigin();
        if (!origin.matches("https://[^/]+(:[0-9]+)?") && !origin.matches("http://localhost(:[0-9]+)?"))
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Email verification origin is not configured");
        return origin;
    }

    private String normalizeEmail(String value) {
        if (value == null || value.isBlank()) throw new AppException(ErrorCode.INVALID_INPUT);
        return value.trim().toLowerCase(Locale.ROOT);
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
