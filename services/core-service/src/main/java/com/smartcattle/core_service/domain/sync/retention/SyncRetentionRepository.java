package com.smartcattle.core_service.domain.sync.retention;

import com.smartcattle.core_service.domain.sync.retention.SyncRetentionPolicy.Candidate;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SyncRetentionRepository {
    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, timeout = 30)
    public List<UUID> farmsAfter(UUID after) {
        return after == null
                ? jdbc.queryForList("SELECT id FROM farms ORDER BY id LIMIT 100", UUID.class)
                : jdbc.queryForList("SELECT id FROM farms WHERE id>? ORDER BY id LIMIT 100", UUID.class, after);
    }

    public boolean tryLockFarm(UUID farmId) {
        return !jdbc.queryForList("SELECT id FROM farms WHERE id=? FOR UPDATE SKIP LOCKED", UUID.class, farmId).isEmpty();
    }

    public Instant databaseTime() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (r, n) -> r.getTimestamp(1).toInstant());
    }

    public int deleteExpiredSnapshot(UUID farmId, Instant now) {
        // One snapshot can own up to 100,000 items: do not batch many large cascades under the farm lock.
        return jdbc.update("""
                DELETE FROM sync_snapshots WHERE id IN (
                    SELECT id FROM sync_snapshots WHERE farm_id=? AND expires_at<=?
                    ORDER BY expires_at,id LIMIT 1)
                """, farmId, Timestamp.from(now));
    }

    public int deleteExpiredCursors(UUID farmId, Instant now) {
        return jdbc.update("""
                DELETE FROM sync_cursors WHERE token_hash IN (
                    SELECT token_hash FROM sync_cursors WHERE farm_id=? AND expires_at<=?
                    ORDER BY expires_at,token_hash LIMIT 1000)
                """, farmId, Timestamp.from(now));
    }

    public int deleteExpiredDeviceEvents(UUID farmId, Instant cutoff) {
        return jdbc.update("""
                DELETE FROM sync_device_events WHERE id IN (
                    SELECT id FROM sync_device_events WHERE farm_id=? AND occurred_at<?
                    ORDER BY occurred_at,id LIMIT 1000)
                """, farmId, Timestamp.from(cutoff));
    }

    public long protectedWatermark(UUID farmId, Instant now, long watermark) {
        return jdbc.queryForObject("""
                SELECT least(?,coalesce(min(watermark),?)) FROM sync_snapshots
                WHERE farm_id=? AND expires_at>?
                """, Long.class, watermark, watermark, farmId, Timestamp.from(now));
    }

    public List<Candidate> candidates(UUID farmId, long floor, long upperBound) {
        // Filter by sequence only. Filtering by age here could silently cross a fresh row or a gap.
        return jdbc.query("""
                SELECT sequence,changed_at FROM sync_change_logs
                WHERE farm_id=? AND sequence>? AND sequence<=? ORDER BY sequence LIMIT 1000
                """, (r, n) -> new Candidate(r.getLong(1), r.getTimestamp(2).toInstant()), farmId, floor, upperBound);
    }

    public int purgePrefix(UUID farmId, long previousFloor, long nextFloor) {
        int deleted = jdbc.update("DELETE FROM sync_change_logs WHERE farm_id=? AND sequence>? AND sequence<=?",
                farmId, previousFloor, nextFloor);
        if (deleted != nextFloor - previousFloor || jdbc.update("""
                UPDATE sync_farm_counters SET retention_floor=?
                WHERE farm_id=? AND retention_floor=? AND last_sequence>=?
                """, nextFloor, farmId, previousFloor, nextFloor) != 1) {
            throw new IllegalStateException("Sync retention prefix changed under farm lock");
        }
        return deleted;
    }
}
