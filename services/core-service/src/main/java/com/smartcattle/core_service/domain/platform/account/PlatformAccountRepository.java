package com.smartcattle.core_service.domain.platform.account;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class PlatformAccountRepository {
    private final JdbcTemplate jdbc;
    private static final String COLUMNS = "id,username,email,display_name,platform_role,enabled,row_version,created_at";
    private static final String FILTER = """
             WHERE (?='' OR strpos(lower(username),lower(?))>0 OR strpos(lower(email),lower(?))>0
                         OR strpos(lower(coalesce(display_name,'')),lower(?))>0)
               AND (?::boolean IS NULL OR enabled=?::boolean)
            """;
    private static final RowMapper<PlatformAccountView> ROW = (rs, row) -> new PlatformAccountView(
            rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("email"),
            rs.getString("display_name"), rs.getString("platform_role"), rs.getBoolean("enabled"),
            rs.getLong("row_version"), rs.getTimestamp("created_at").toInstant());

    public List<PlatformAccountView> list(String query, Boolean enabled, int size, long offset) {
        return jdbc.query("SELECT " + COLUMNS + " FROM users" + FILTER
                        + " ORDER BY created_at DESC,id ASC LIMIT ? OFFSET ?", ROW,
                query, query, query, query, enabled, enabled, size, offset);
    }

    public long count(String query, Boolean enabled) {
        return jdbc.queryForObject("SELECT count(*) FROM users" + FILTER, Long.class,
                query, query, query, query, enabled, enabled);
    }

    public PlatformAccountView get(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM users WHERE id=?", ROW, id)
                .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
    }

    public List<PlatformAccountView> lockActorAndTarget(UUID actorId, UUID targetId) {
        // Consistent ordering prevents two administrators locking one another in reverse order.
        return jdbc.query("SELECT " + COLUMNS + " FROM users WHERE id IN (?,?) ORDER BY id FOR UPDATE",
                ROW, actorId, targetId);
    }

    public void change(PlatformAccountView before, ChangeAccountStatusRequest request, UUID actorId) {
        int changed = jdbc.update("""
                UPDATE users SET enabled=?,row_version=row_version+1,token_version=token_version+1
                WHERE id=? AND row_version=?
                """, request.enabled(), before.id(), before.version());
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT);
        jdbc.update("UPDATE refresh_tokens SET revoked=TRUE WHERE user_id=? AND revoked=FALSE", before.id());
        jdbc.update("""
                INSERT INTO user_status_audit_logs
                  (id,user_id,actor_id,from_enabled,to_enabled,from_version,to_version,reason)
                VALUES (?,?,?,?,?,?,?,?)
                """, UUID.randomUUID(), before.id(), actorId, before.enabled(), request.enabled(),
                before.version(), before.version() + 1, request.reason());
    }
}
