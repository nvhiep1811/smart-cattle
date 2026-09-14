package com.smartcattle.core_service.domain.auth.service;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.nio.charset.StandardCharsets;

@Service
public class PasswordService {

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public String encode(String rawPassword) {
        validateNewPassword(rawPassword);
        return passwordEncoder.encode(rawPassword);
    }

    public void validateNewPassword(String rawPassword) {
        if (rawPassword == null || rawPassword.length() < 8 || rawPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new AppException(
                    ErrorCode.INVALID_INPUT,
                    "Password must contain at least 8 characters and at most 72 UTF-8 bytes");
        }
    }

    public boolean matches(String rawPassword, String encodedPassword) {
        if (rawPassword == null || rawPassword.getBytes(StandardCharsets.UTF_8).length > 72) return false;
        return passwordEncoder.matches(rawPassword, encodedPassword);
    }

    public PasswordEncoder getPasswordEncoder() {
        return passwordEncoder;
    }
}
