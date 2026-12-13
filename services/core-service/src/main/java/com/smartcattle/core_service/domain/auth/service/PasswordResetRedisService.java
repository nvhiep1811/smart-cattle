package com.smartcattle.core_service.domain.auth.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerPasswordResets.Scope;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetRedisService {

    private static final String RESET_TOKEN_KEY_PREFIX = "auth:reset_token:";
    /** The reset-token key of the account's latest owner-issued worker code, so a new code voids the previous one. */
    private static final String WORKER_CODE_KEY_PREFIX = "auth:worker_reset_code:";
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper json;

    record WorkerCode(ResetToken credential, long tokenVersion, AuthenticationOrigin issuer, Scope scope) {
        @Override public String toString() { return "WorkerCode[REDACTED]"; }
    }

    /**
     * Stores a password reset token in Redis with automatic TTL expiration (e.g. 15 minutes)
     */
    public void saveResetToken(String resetToken, UUID userId, String encodedPassword, long ttlMinutes) {
        String key = resetKey(resetToken);
        ResetToken capability = ResetToken.forCredential(userId, encodedPassword);
        stringRedisTemplate.opsForValue().set(key, userId + ":" + capability.credentialFingerprint(), Duration.ofMinutes(ttlMinutes));
        log.info("Stored password reset token in Redis for user ID {}, expires in {}m", userId, ttlMinutes);
    }

    /**
     * Stores an owner-issued worker reset code as a reset token (same single-use, credential-bound capability as the
     * emailed link) and deletes the account's previous code, so only the newest handed-over code works.
     */
    void replaceWorkerResetCode(String code, WorkerCode grant, Duration ttl) {
        UUID userId = grant.credential().userId();
        String latest = WORKER_CODE_KEY_PREFIX + userId;
        String previous = stringRedisTemplate.opsForValue().getAndDelete(latest);
        if (previous != null) stringRedisTemplate.delete(previous);
        String key = resetKey(code);
        try {
            stringRedisTemplate.opsForValue().set(key, json.writeValueAsString(grant), ttl);
        } catch (JsonProcessingException failed) {
            throw new IllegalStateException("Could not encode worker reset authorization", failed);
        }
        stringRedisTemplate.opsForValue().set(latest, key, ttl);
        log.info("Stored worker reset code for user ID {}, expires in {}", userId, ttl);
    }

    Optional<WorkerCode> workerCode(String code, boolean consume) {
        var values = stringRedisTemplate.opsForValue();
        String payload = consume ? values.getAndDelete(resetKey(code)) : values.get(resetKey(code));
        // Pre-cutover worker codes have no issuer or membership binding. Never interpret them as email links.
        if (payload == null || !payload.startsWith("{")) return Optional.empty();
        try {
            WorkerCode grant = json.readValue(payload, WorkerCode.class);
            return Optional.ofNullable(grant).filter(value -> value.issuer() != null && value.scope() != null
                    && value.credential() != null && value.credential().userId() != null);
        } catch (JsonProcessingException invalid) {
            return Optional.empty();
        }
    }

    /**
     * Retrieves the userId associated with a reset token if valid and not expired
     */
    public Optional<UUID> getUserIdByResetToken(String resetToken) {
        String key = resetKey(resetToken);
        return decode(stringRedisTemplate.opsForValue().get(key)).map(ResetToken::userId);
    }

    /**
     * Consumes and deletes a reset token from Redis to ensure single-use security
     */
    public Optional<ResetToken> consumeResetToken(String resetToken) {
        String key = resetKey(resetToken);
        return decode(stringRedisTemplate.opsForValue().getAndDelete(key));
    }

    private static String resetKey(String resetToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(resetToken.getBytes(StandardCharsets.UTF_8));
            return RESET_TOKEN_KEY_PREFIX + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private Optional<ResetToken> decode(String value) {
        // UUID-only legacy capabilities cannot prove which credential they were issued against.
        if (value == null || value.length() != 101 || value.charAt(36) != ':') return Optional.empty();
        String fingerprint = value.substring(37);
        if (!fingerprint.matches("[0-9a-f]{64}")) return Optional.empty();
        try { return Optional.of(new ResetToken(UUID.fromString(value.substring(0, 36)), fingerprint)); }
        catch (IllegalArgumentException invalid) { return Optional.empty(); }
    }

    public record ResetToken(UUID userId, String credentialFingerprint) {
        public static ResetToken forCredential(UUID userId, String encodedPassword) {
            if (encodedPassword == null || encodedPassword.isBlank()) throw new IllegalArgumentException("Missing credential");
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(encodedPassword.getBytes(StandardCharsets.UTF_8));
                return new ResetToken(userId, HexFormat.of().formatHex(digest));
            } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        }

        public boolean matchesCredential(String encodedPassword) {
            return encodedPassword != null && !encodedPassword.isBlank()
                    && credentialFingerprint.equals(forCredential(userId, encodedPassword).credentialFingerprint());
        }
    }
}
