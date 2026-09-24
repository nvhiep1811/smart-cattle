package com.smartcattle.core_service.domain.auth.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.PasskeyReauthenticationRequest;
import com.smartcattle.core_service.domain.auth.dto.PasskeyReauthenticationResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PasskeyReauthenticationService {
    static final Duration PROOF_TTL = Duration.ofMinutes(5);
    private static final String REDIS_PREFIX = "auth:passkey:reauth:";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository users;
    private final PasswordService passwords;
    private final PasswordLoginThrottle throttle;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public record ReauthenticationSession(UUID userId, long tokenVersion, long authenticatedAtEpochMillis) { }
    public record ReauthenticationContext(Instant authenticatedAt, long tokenVersion) { }

    public PasskeyReauthenticationResponse reauthenticate(User principal, PasskeyReauthenticationRequest request) {
        User user = users.findById(principal.getId())
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        throttle.checkAllowedForAccount(user.getId());
        if (!user.isEnabled() || !passwords.matches(request.getPassword(), user.getPassword())) {
            throttle.recordFailureForAccount(user.getId());
            throw new AppException(ErrorCode.INVALID_CREDENTIALS);
        }
        throttle.clearForAccount(user.getId());

        byte[] random = new byte[32];
        SECURE_RANDOM.nextBytes(random);
        String proof = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        long authenticatedAt = Instant.now().toEpochMilli();
        ReauthenticationSession session = new ReauthenticationSession(user.getId(), user.getTokenVersion(), authenticatedAt);
        try {
            redis.opsForValue().set(key(proof), json.writeValueAsString(session), PROOF_TTL);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not encode passkey reauthentication proof", exception);
        }
        return PasskeyReauthenticationResponse.builder()
                .proof(proof)
                .expiresAt(Instant.ofEpochMilli(authenticatedAt).plus(PROOF_TTL))
                .build();
    }

    public ReauthenticationContext consume(User principal, String proof) {
        if (proof == null || proof.isBlank() || proof.length() > 128) throw invalidProof();
        String sessionJson = redis.opsForValue().getAndDelete(key(proof));
        if (sessionJson == null) throw invalidProof();

        ReauthenticationSession session;
        try {
            session = json.readValue(sessionJson, ReauthenticationSession.class);
        } catch (JsonProcessingException exception) {
            throw invalidProof();
        }
        User current = users.findById(principal.getId()).orElseThrow(this::invalidProof);
        Instant authenticatedAt = Instant.ofEpochMilli(session.authenticatedAtEpochMillis());
        Instant now = Instant.now();
        if (!current.isEnabled() || !current.getId().equals(session.userId())
                || current.getTokenVersion() != session.tokenVersion()
                || authenticatedAt.isAfter(now) || authenticatedAt.isBefore(now.minus(PROOF_TTL))) {
            throw invalidProof();
        }
        return new ReauthenticationContext(authenticatedAt, session.tokenVersion());
    }

    private String key(String proof) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(proof.getBytes(StandardCharsets.UTF_8));
            return REDIS_PREFIX + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private AppException invalidProof() {
        return new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Recent password reauthentication is required");
    }
}
