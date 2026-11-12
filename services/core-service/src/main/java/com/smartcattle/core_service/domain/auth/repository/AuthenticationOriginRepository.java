package com.smartcattle.core_service.domain.auth.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import java.util.UUID;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository @RequiredArgsConstructor
public class AuthenticationOriginRepository {
    private final JdbcTemplate jdbc;

    public boolean lockCurrent(AuthenticationOrigin origin) {
        boolean accountCurrent = !jdbc.queryForList("""
                SELECT id FROM users WHERE id=? AND enabled=true AND token_version=?
                AND authentication_generation>=? FOR UPDATE
                """, UUID.class, origin.userId(), origin.tokenVersion(), origin.generation()).isEmpty();
        // A separate statement after the USER lock sees a logout committed while we waited.
        return accountCurrent && !isRevoked(origin);
    }

    public boolean isRevoked(AuthenticationOrigin origin) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM revoked_authentication_origins
                    WHERE user_id=? AND token_version=? AND authentication_generation=?)
                """, Boolean.class, origin.userId(), origin.tokenVersion(), origin.generation()));
    }

    public Set<Long> revokedGenerations(UUID user, long version, Collection<Long> generations) {
        if (generations.isEmpty()) return Set.of();
        return new NamedParameterJdbcTemplate(jdbc).query("""
                SELECT authentication_generation FROM revoked_authentication_origins
                WHERE user_id=:user AND token_version=:version AND authentication_generation IN (:generations)
                """, Map.of("user", user, "version", version, "generations", generations), (r, n) -> r.getLong(1))
                .stream().collect(Collectors.toUnmodifiableSet());
    }

    public long lockLatestGeneration(UUID user) {
        return jdbc.query("SELECT authentication_generation FROM users WHERE id=? FOR UPDATE",
                (row, index) -> row.getLong(1), user).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
    }
}
