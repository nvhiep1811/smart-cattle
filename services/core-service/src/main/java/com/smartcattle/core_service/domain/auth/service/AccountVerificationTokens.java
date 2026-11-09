package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

final class AccountVerificationTokens {
    private static final SecureRandom RANDOM = new SecureRandom();
    private AccountVerificationTokens() { }

    static String issue() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String purpose, String token) {
        if (token == null || token.isBlank() || token.length() > 256) throw new AppException(ErrorCode.INVALID_INPUT);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((purpose + ":" + token).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    static String email(String value) {
        if (value == null || value.length() > 150 || !value.matches("^[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]+$")) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return value.strip().toLowerCase(Locale.ROOT);
    }
}
