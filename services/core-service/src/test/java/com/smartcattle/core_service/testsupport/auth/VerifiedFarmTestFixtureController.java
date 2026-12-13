package com.smartcattle.core_service.testsupport.auth;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.auth.api.AuthRegistrationAccounts;
import com.smartcattle.core_service.domain.auth.api.VerifiedAccountSessions;
import com.smartcattle.core_service.domain.auth.api.AuthMembershipView;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.auth.dto.UserDto;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRepository;
import com.smartcattle.core_service.domain.farm.service.FarmEmailVerificationService;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Test-classpath-only fixture for domain tests written before email verification existed. */
@RestController
@RequiredArgsConstructor
public class VerifiedFarmTestFixtureController {
    private final FarmEmailVerificationService verification;
    private final JdbcTemplate jdbc;
    private final AuthRegistrationAccounts accounts;
    private final FarmRepository farms;
    private final FarmMembershipRepository memberships;
    private final VerifiedAccountSessions sessions;
    private final AuthService authService;
    private final JwtService jwt;

    @PostMapping("/test/farms")
    @Transactional
    public ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody OnboardingRequest request) {
        if (beforeSignupProfile()) return created(legacyVerifiedFarm(request));
        // Fixture owners stand for real signups, which always accept the terms on the form.
        verification.register(new OnboardingRequest(request.username(), request.email(), request.password(),
                request.displayName(), request.farmName(), request.address(), request.provinceCode(),
                request.countryCode(), request.phone(), request.herdSize(), true));
        String token = UUID.randomUUID().toString();
        int updated = jdbc.update("""
                UPDATE farm_registration_drafts SET token_hash=?
                WHERE username=? AND email=?
                """, hash(token), request.username().trim(), request.email().trim().toLowerCase(Locale.ROOT));
        if (updated != 1) throw new IllegalStateException("Test registration draft was not created");
        AuthResponse session = verification.confirm(token, request.password(), true, true);
        jdbc.update("DELETE FROM email_outbox WHERE recipient=? AND template_id='FARM_EMAIL_VERIFICATION' "
                + "AND status='CANCELED'", request.email().trim().toLowerCase(Locale.ROOT));
        return created(session);
    }

    private static ResponseEntity<ApiResponse<AuthResponse>> created(AuthResponse session) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("EMAIL_VERIFIED", "Verified farm fixture created", session));
    }

    /** Migration tests seed on a schema pinned before V148/V150, without the signup profile or users.locale. */
    private boolean beforeSignupProfile() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regclass('farm_registration_profiles') IS NULL", Boolean.class));
    }

    /** What email confirmation creates, minus the draft and the signup profile. */
    private AuthResponse legacyVerifiedFarm(OnboardingRequest request) {
        var user = accounts.createVerified(request.username().trim(), request.email().trim().toLowerCase(Locale.ROOT),
                accounts.passwordHash(request.password()),
                request.displayName() == null ? request.username().trim() : request.displayName().trim());
        Farm farm = new Farm();
        farm.setName(request.farmName().trim());
        farm.setAddress(request.address());
        farm.setCountryCode(request.countryCode() == null ? "VN" : request.countryCode());
        farm.setProvinceCode(request.provinceCode());
        farms.saveAndFlush(farm);
        FarmMembership membership = new FarmMembership();
        membership.setFarm(farm);
        membership.setUser(user);
        membership.setFarmRole(FarmRole.FARM_OWNER);
        memberships.saveAndFlush(membership);
        // Migration fixtures intentionally predate owner-level terms.
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,auto_renew)
                SELECT ?,?,id,'ACTIVE',CURRENT_TIMESTAMP,FALSE FROM service_plans WHERE is_default
                """, UUID.randomUUID(), farm.getId());
        // Tokens without the full profile read: an old schema lacks newer user columns such as locale (V150).
        AuthResponse session = AuthResponse.builder().token(jwt.generateToken(user))
                .refreshToken(authService.createRefreshToken(user)).tokenType("Bearer").build();
        session.setUser(UserDto.builder().id(user.getId()).username(user.getUsername()).email(user.getEmail())
                .displayName(user.getDisplayName())
                .memberships(List.of(new AuthMembershipView(membership.getId(), farm.getId(), farm.getName(),
                        FarmRole.FARM_OWNER.name(), "ACTIVE", "ACTIVE")))
                .build());
        return session;
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
