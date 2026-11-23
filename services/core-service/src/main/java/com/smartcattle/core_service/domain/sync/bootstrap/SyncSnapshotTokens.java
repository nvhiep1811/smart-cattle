package com.smartcattle.core_service.domain.sync.bootstrap;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** Deliberately separate page-token purpose/storage from ACK-able change cursors. */
final class SyncSnapshotTokens {
    private static final SecureRandom RANDOM = new SecureRandom();
    private SyncSnapshotTokens() { }
    static String create() {
        byte[] bytes = new byte[32]; RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    static String hash(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw new AppException(ErrorCode.SYNC_CURSOR_INVALID);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException("SHA-256 is unavailable", ex); }
    }
}
