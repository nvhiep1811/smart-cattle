package com.smartcattle.core_service.domain.sync.cursor;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Internal API: issue only after constructing the delivered page, or completing bootstrap.
 * The caller must keep issuance and source reads in the same transaction. No public mint endpoint. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SyncCursorService {
    private static final int PROTOCOL_VERSION = 1;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SyncCursorAccess access;
    private final SyncCursorRepository cursors;

    public IssuedCursor issue(UUID farmId, UUID deviceId, long sequence) {
        Binding binding = access.lock(farmId, deviceId);
        var position = cursors.position(farmId);
        if (sequence < 0 || sequence > position.watermark()) throw new AppException(ErrorCode.SYNC_CURSOR_INVALID);
        if (sequence < position.floor()) throw new AppException(ErrorCode.SYNC_BOOTSTRAP_REQUIRED);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = cursors.insert(hash(token), binding, PROTOCOL_VERSION, sequence);
        return new IssuedCursor(token, expiresAt);
    }

    public ResolvedCursor resolve(UUID farmId, UUID deviceId, String token) {
        Binding binding = access.lock(farmId, deviceId);
        // Canonical format also bounds hashing work. Never include token text in exceptions or logs.
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw new AppException(ErrorCode.SYNC_CURSOR_INVALID);
        var cursor = cursors.find(hash(token), binding).orElseThrow(() -> new AppException(ErrorCode.SYNC_CURSOR_INVALID));
        if (cursor.scopeVersion() != binding.scopeVersion() || !cursor.farmRole().equals(binding.farmRole())) {
            throw new AppException(ErrorCode.SYNC_SCOPE_CHANGED);
        }
        if (cursor.expired() || cursor.protocolVersion() != PROTOCOL_VERSION) {
            throw new AppException(ErrorCode.SYNC_BOOTSTRAP_REQUIRED);
        }
        var position = cursors.position(farmId);
        if (cursor.sequence() < position.floor()) throw new AppException(ErrorCode.SYNC_BOOTSTRAP_REQUIRED);
        if (cursor.sequence() > position.watermark()) throw new AppException(ErrorCode.SYNC_CURSOR_INVALID);
        return new ResolvedCursor(binding, cursor.sequence());
    }

    private String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    public record IssuedCursor(String cursor, Instant expiresAt) { }
    public record ResolvedCursor(Binding binding, long sequence) { }
}
