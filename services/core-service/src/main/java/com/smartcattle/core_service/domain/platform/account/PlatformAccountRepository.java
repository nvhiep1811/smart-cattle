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
    private static final String COLUMNS = "id,username,email,display_name,platform_role,enabled,row_version,created_at,"
            + "(SELECT count(*) FROM farm_memberships m WHERE m.user_id=users.id AND m.status='ACTIVE'"
            + " AND m.farm_role='FARM_OWNER') AS owned_farms,"
            + "(SELECT count(*) FROM farm_memberships m WHERE m.user_id=users.id AND m.status='ACTIVE'"
            + " AND m.farm_role='FIELD_WORKER') AS worker_farms,"
            + "(SELECT s.last_seen_at FROM user_last_seen s WHERE s.user_id=users.id) AS last_seen_at";
    /**
     * Accent-insensitive search over username, email and display name (the folded, trigram-indexed search_key; the
     * caller escapes LIKE wildcards), enabled state, and idle accounts: never active, or not in the last N days.
     */
    private static final String FILTER = """
             WHERE (?='' OR search_key LIKE fold_vi(?))
               AND (?::boolean IS NULL OR enabled=?::boolean)
               AND (?::int IS NULL OR NOT EXISTS (SELECT 1 FROM user_last_seen s WHERE s.user_id=users.id
                      AND s.last_seen_at >= now() - make_interval(days => ?::int)))
            """;
    private static final RowMapper<PlatformAccountView> ROW = (rs, row) -> new PlatformAccountView(
            rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("email"),
            rs.getString("display_name"), rs.getString("platform_role"), rs.getBoolean("enabled"),
            rs.getLong("row_version"), rs.getTimestamp("created_at").toInstant(),
            rs.getLong("owned_farms"), rs.getLong("worker_farms"),
            rs.getTimestamp("last_seen_at") == null ? null : rs.getTimestamp("last_seen_at").toInstant());

    /** Every farm the account belongs to, owners first, with the farm's state and its current plan. */
    public List<PlatformUserFarmView> farmsOf(UUID userId) {
        return jdbc.query("""
                SELECT f.id AS farm_id, f.name AS farm_name, f.status AS farm_status, f.country_code,
                       p.name AS province_name, m.farm_role, m.status AS membership_status,
                       m.created_at AS joined_at, sp.name AS plan_name, coalesce(sp.price, 0) > 0 AS plan_paid,
                       fs.expires_at
                FROM farm_memberships m
                JOIN farms f ON f.id = m.farm_id
                LEFT JOIN provinces p ON p.code = f.province_code
                LEFT JOIN LATERAL (
                    SELECT s.service_plan_id, s.expires_at FROM farm_subscriptions s
                    WHERE s.farm_id = f.id AND s.status = 'ACTIVE'
                    ORDER BY s.started_at DESC LIMIT 1) fs ON TRUE
                LEFT JOIN service_plans sp ON sp.id = fs.service_plan_id
                WHERE m.user_id = ?
                ORDER BY (m.farm_role = 'FARM_OWNER') DESC, m.created_at ASC, f.id ASC
                """, (rs, row) -> new PlatformUserFarmView(
                        rs.getObject("farm_id", UUID.class), rs.getString("farm_name"),
                        rs.getString("farm_status"), rs.getString("province_name"), rs.getString("country_code"),
                        rs.getString("farm_role"), rs.getString("membership_status"),
                        rs.getTimestamp("joined_at").toInstant(), rs.getString("plan_name"),
                        rs.getBoolean("plan_paid"),
                        rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant()),
                userId);
    }

    public List<PlatformAccountView> list(String query, String pattern, Boolean enabled, Integer idleDays, int size,
                                          long offset) {
        return jdbc.query("SELECT " + COLUMNS + " FROM users" + FILTER
                        + " ORDER BY created_at DESC,id ASC LIMIT ? OFFSET ?", ROW,
                query, pattern, enabled, enabled, idleDays, idleDays, size, offset);
    }

    public long count(String query, String pattern, Boolean enabled, Integer idleDays) {
        return jdbc.queryForObject("SELECT count(*) FROM users" + FILTER, Long.class,
                query, pattern, enabled, enabled, idleDays, idleDays);
    }

    public PlatformAccountView get(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM users WHERE id=?", ROW, id)
                .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
    }

    public List<PlatformAccountView> lockActorAndTarget(UUID actorId, UUID targetId) {
        // Consistent ordering prevents two administrators locking one another in reverse order. NO KEY UPDATE: the
        // change never touches the key, so rows elsewhere that reference these accounts (activity, tasks, readings)
        // keep inserting instead of waiting for the lock to end; two status changes still exclude each other.
        return jdbc.query("SELECT " + COLUMNS
                        + " FROM users WHERE id IN (?,?) ORDER BY id FOR NO KEY UPDATE OF users",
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
