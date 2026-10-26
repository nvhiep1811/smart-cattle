package com.smartcattle.core_service.testsupport.auth;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.service.FarmEmailVerificationService;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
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

    @PostMapping("/test/farms")
    @Transactional
    public ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody OnboardingRequest request) {
        verification.register(request);
        String token = UUID.randomUUID().toString();
        int updated = jdbc.update("""
                UPDATE farm_registration_drafts SET token_hash=?
                WHERE username=? AND email=?
                """, hash(token), request.username().trim(), request.email().trim().toLowerCase(Locale.ROOT));
        if (updated != 1) throw new IllegalStateException("Test registration draft was not created");
        AuthResponse session = verification.confirm(token);
        jdbc.update("DELETE FROM email_outbox WHERE recipient=? AND template_id='FARM_EMAIL_VERIFICATION' "
                + "AND status='CANCELED'", request.email().trim().toLowerCase(Locale.ROOT));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("EMAIL_VERIFIED", "Verified farm fixture created", session));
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
