package com.smartcattle.core_service.domain.sync.ack;

import com.smartcattle.core_service.domain.farm.api.WorkerSyncHistoryAccess;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Package-private persistence for worker sync activity history. Implements the consumer port in
 * domain.farm.api so the domain dependency graph remains strictly acyclic (sync -> farm).
 */
@Repository
@RequiredArgsConstructor
class SyncDeviceEventRepository implements WorkerSyncHistoryAccess {
    private static final Duration APP_OPEN_COALESCE_WINDOW = Duration.ofMinutes(15);
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    void record(Binding binding, SyncEventKind kind, int itemsSent, Instant occurredAt) {
        if (kind == SyncEventKind.APP_OPEN) {
            Timestamp since = Timestamp.from(occurredAt.minus(APP_OPEN_COALESCE_WINDOW));
            Integer recent = jdbc.queryForObject("""
                    SELECT count(*) FROM sync_device_events
                    WHERE farm_id=? AND device_id=? AND event_kind='APP_OPEN' AND occurred_at>=?
                    """, Integer.class, binding.farmId(), binding.deviceId(), since);
            if (recent != null && recent > 0) return;
        }
        int safeItems = kind == SyncEventKind.OUTBOX_FLUSH ? Math.clamp(itemsSent, 0, 500) : 0;
        jdbc.update("""
                INSERT INTO sync_device_events
                    (id, farm_id, farm_membership_id, device_id, event_kind, platform, app_version, items_sent, occurred_at)
                SELECT ?, ?, ?, d.id, ?, d.platform, d.app_version, ?, ?
                FROM sync_devices d
                WHERE d.id=? AND d.farm_membership_id=?
                """,
                UUID.randomUUID(), binding.farmId(), binding.membershipId(), kind.name(),
                safeItems, Timestamp.from(occurredAt), binding.deviceId(), binding.membershipId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncEvent> recentEvents(UUID farmId, UUID membershipId, int limit) {
        int capped = Math.clamp(limit, 1, 50);
        return jdbc.query("""
                SELECT id, device_id, event_kind, platform, app_version, items_sent, occurred_at
                FROM sync_device_events
                WHERE farm_id=? AND farm_membership_id=?
                ORDER BY occurred_at DESC, id DESC
                LIMIT ?
                """, (rs, n) -> new SyncEvent(
                rs.getObject("id", UUID.class),
                rs.getObject("device_id", UUID.class),
                rs.getString("event_kind"),
                rs.getString("platform"),
                rs.getString("app_version"),
                rs.getInt("items_sent"),
                rs.getTimestamp("occurred_at").toInstant()),
                farmId, membershipId, capped);
    }
}
