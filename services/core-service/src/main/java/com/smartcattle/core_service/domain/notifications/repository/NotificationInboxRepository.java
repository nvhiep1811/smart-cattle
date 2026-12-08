package com.smartcattle.core_service.domain.notifications.repository;

import com.smartcattle.core_service.domain.notifications.dto.NotificationView;

import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
@RequiredArgsConstructor
public class NotificationInboxRepository {
    private static final String VISIBLE_TO_RECIPIENT = """
            recipient_user_id=? AND (
                (related_resource_type IS DISTINCT FROM 'OWNER_PLAN_TERM' AND farm_id IS NOT DISTINCT FROM CAST(? AS uuid))
                OR (related_resource_type='OWNER_PLAN_TERM' AND EXISTS (
                    SELECT 1 FROM farm_memberships m
                    WHERE m.user_id=notifications.recipient_user_id AND m.farm_id=?
                        AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                ))
            )
            """;

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public PageResponse<NotificationView> list(UUID user, UUID farm, boolean unreadOnly, int page, int size) {
        String where = " WHERE " + VISIBLE_TO_RECIPIENT
                + (unreadOnly ? " AND read_at IS NULL" : "");
        long count = jdbc.queryForObject("SELECT count(*) FROM notifications" + where, Long.class, user, farm, farm);
        var items = jdbc.query("SELECT * FROM notifications" + where + " ORDER BY sent_at DESC,id DESC LIMIT ? OFFSET ?",
                this::map, user, farm, farm, size, (long) page * size);
        return PageResponse.of(items, page, size, count);
    }

    public Optional<NotificationView> read(UUID user, UUID farm, UUID id) {
        return jdbc.query("""
                UPDATE notifications SET read_at=COALESCE(read_at,CURRENT_TIMESTAMP)
                WHERE id=? AND
                """ + VISIBLE_TO_RECIPIENT + "RETURNING *", this::map, id, user, farm, farm).stream().findFirst();
    }

    private NotificationView map(ResultSet row, int index) throws SQLException {
        var readAt = row.getTimestamp("read_at");
        return new NotificationView(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getString("type"), row.getString("title"), row.getString("content"), row.getString("priority"),
                row.getTimestamp("sent_at").toInstant(), readAt == null ? null : readAt.toInstant(),
                row.getString("related_resource_type"), row.getObject("related_resource_id", UUID.class),
                row.getString("event_code"), json.readValue(row.getString("event_params"), new TypeReference<Map<String, Object>>() { }));
    }
}
