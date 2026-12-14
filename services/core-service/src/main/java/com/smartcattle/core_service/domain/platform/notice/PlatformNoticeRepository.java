package com.smartcattle.core_service.domain.platform.notice;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
class PlatformNoticeRepository {
    private static final TypeReference<Map<String, Object>> DETAILS = new TypeReference<>() {};
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    /**
     * Records an occurrence. While an unread row exists for the same kind and subject it is folded in: newer time,
     * newer details, count + 1. Returns true when a new row was created (first occurrence since last read).
     */
    boolean record(PlatformNoticeKind kind, UUID subjectId, UUID farmId, Map<String, Object> details) {
        Boolean inserted = jdbc.queryForObject("""
                INSERT INTO platform_notifications(kind, subject_id, farm_id, details)
                VALUES (?, ?, ?, ?::jsonb)
                ON CONFLICT (kind, subject_id) WHERE read_at IS NULL DO UPDATE
                    SET created_at = now(), details = EXCLUDED.details,
                        event_count = platform_notifications.event_count + 1,
                        farm_id = coalesce(EXCLUDED.farm_id, platform_notifications.farm_id)
                RETURNING (xmax = 0)
                """, Boolean.class, kind.name(), subjectId, farmId, json.writeValueAsString(details));
        return Boolean.TRUE.equals(inserted);
    }

    List<PlatformNoticeView> recent(int limit) {
        return jdbc.query("""
                SELECT n.id, n.kind, n.subject_id, n.farm_id, f.name AS farm_name, n.details::text AS details,
                       n.event_count, n.created_at, n.read_at
                FROM platform_notifications n LEFT JOIN farms f ON f.id = n.farm_id
                ORDER BY n.created_at DESC, n.id DESC LIMIT ?
                """, this::view, limit);
    }

    Map<PlatformNoticeKind.Group, Long> unreadByGroup() {
        Map<PlatformNoticeKind.Group, Long> counts = new EnumMap<>(PlatformNoticeKind.Group.class);
        for (var group : PlatformNoticeKind.Group.values()) counts.put(group, 0L);
        jdbc.query("SELECT kind, count(*) FROM platform_notifications WHERE read_at IS NULL GROUP BY kind", rs -> {
            var group = PlatformNoticeKind.valueOf(rs.getString(1)).group();
            counts.merge(group, rs.getLong(2), Long::sum);
        });
        return counts;
    }

    boolean markRead(UUID id) {
        return jdbc.update("UPDATE platform_notifications SET read_at = now() WHERE id = ? AND read_at IS NULL", id) > 0
                || exists(id);
    }

    int markSubjectRead(UUID subjectId) {
        return jdbc.update("UPDATE platform_notifications SET read_at = now() WHERE subject_id = ? AND read_at IS NULL",
                subjectId);
    }

    int markAllRead() {
        return jdbc.update("UPDATE platform_notifications SET read_at = now() WHERE read_at IS NULL");
    }

    /** Enabled Super Admin accounts: the bell's email recipients. */
    List<UUID> superAdmins() {
        return jdbc.queryForList(
                "SELECT id FROM users WHERE platform_role = 'SUPER_ADMIN' AND enabled ORDER BY created_at, id", UUID.class);
    }

    private boolean exists(UUID id) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM platform_notifications WHERE id = ?", Integer.class, id);
        return n != null && n > 0;
    }

    private PlatformNoticeView view(ResultSet rs, int row) throws SQLException {
        var kind = PlatformNoticeKind.valueOf(rs.getString("kind"));
        Timestamp read = rs.getTimestamp("read_at");
        return new PlatformNoticeView(rs.getObject("id", UUID.class), kind, kind.group(),
                rs.getObject("subject_id", UUID.class), rs.getObject("farm_id", UUID.class), rs.getString("farm_name"),
                json.readValue(rs.getString("details"), DETAILS), rs.getInt("event_count"),
                rs.getTimestamp("created_at").toInstant(), read == null ? null : read.toInstant());
    }
}
