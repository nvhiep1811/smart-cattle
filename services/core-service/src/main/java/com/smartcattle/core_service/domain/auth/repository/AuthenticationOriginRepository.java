package com.smartcattle.core_service.domain.auth.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository @RequiredArgsConstructor
public class AuthenticationOriginRepository {
    private final JdbcTemplate jdbc;

    public long lockLatestGeneration(UUID user) {
        return jdbc.query("SELECT authentication_generation FROM users WHERE id=? FOR UPDATE",
                (row, index) -> row.getLong(1), user).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
    }
}
