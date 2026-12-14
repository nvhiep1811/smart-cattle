package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence for shared 5-hour fixed owner AI quota windows and operation allocations (High 03).
 */
@Repository
@RequiredArgsConstructor
public class OwnerAiWindowRepository {
    private final JdbcTemplate jdbc;

    public record WindowState(UUID id, UUID ownerId, AiMeter meter, Instant start, Instant end, long used, long reserved) {}

    public record AllocationRow(UUID id, UUID ownerId, AiMeter meter, String source, UUID windowId, String state) {}

    /** Lock key is strictly (owner, meter) — invariant across farms AND across UTC month boundaries (T16). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockOwnerMeter(UUID owner, AiMeter meter) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null,
                "owner-ai-window:" + owner + ":" + meter.name());
    }

    public Optional<WindowState> findActiveWindow(UUID owner, AiMeter meter, Instant now, boolean forUpdate) {
        String sql = """
                SELECT id, owner_user_id, meter, window_start, window_end, used, reserved
                FROM owner_ai_quota_windows
                WHERE owner_user_id = ? AND meter = ?
                  AND window_start <= ? AND window_end > ?
                """ + (forUpdate ? " FOR UPDATE" : "");
        return jdbc.query(sql, (rs, row) -> new WindowState(
                rs.getObject("id", UUID.class),
                rs.getObject("owner_user_id", UUID.class),
                AiMeter.valueOf(rs.getString("meter")),
                rs.getTimestamp("window_start").toInstant(),
                rs.getTimestamp("window_end").toInstant(),
                rs.getLong("used"),
                rs.getLong("reserved")), owner, meter.name(), Timestamp.from(now), Timestamp.from(now))
                .stream().findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public WindowState openWindow(UUID owner, AiMeter meter, Instant start, Instant end) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO owner_ai_quota_windows(id, owner_user_id, meter, window_start, window_end, used, reserved)
                VALUES (?, ?, ?, ?, ?, 0, 0)
                """, id, owner, meter.name(), Timestamp.from(start), Timestamp.from(end));
        return findWindowById(id, true).orElseThrow(() -> new AppException(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reservePlanWindowSlot(UUID operationId, UUID owner, AiMeter meter, UUID windowId) {
        int updated = jdbc.update("""
                UPDATE owner_ai_quota_windows
                SET reserved = reserved + 1
                WHERE id = ? AND owner_user_id = ? AND meter = ?
                """, windowId, owner, meter.name());
        if (updated != 1) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        jdbc.update("""
                INSERT INTO owner_ai_operation_allocations(
                    id, recorded_operation_id, operation_id, owner_user_id, meter, source, window_id, state)
                VALUES (?, ?, ?, ?, ?, 'PLAN_WINDOW', ?, 'RESERVED')
                """, UUID.randomUUID(), operationId, operationId, owner, meter.name(), windowId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<WindowState> commitAllocation(UUID operationId, Instant now) {
        var alloc = lockAllocationByOperation(operationId).orElse(null);
        if (alloc == null || !"RESERVED".equals(alloc.state()) || !"PLAN_WINDOW".equals(alloc.source())
                || alloc.windowId() == null) {
            return Optional.empty();
        }
        lockOwnerMeter(alloc.ownerId(), alloc.meter());
        int updatedAlloc = jdbc.update("""
                UPDATE owner_ai_operation_allocations
                SET state = 'COMMITTED', settled_at = ?
                WHERE id = ? AND state = 'RESERVED'
                """, Timestamp.from(now), alloc.id());
        if (updatedAlloc != 1) return Optional.empty();
        int updatedWin = jdbc.update("""
                UPDATE owner_ai_quota_windows
                SET used = used + 1, reserved = reserved - 1
                WHERE id = ? AND reserved >= 1
                """, alloc.windowId());
        if (updatedWin != 1) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        return findWindowById(alloc.windowId(), false);
    }

    /**
     * Releases a reserved window slot on failure/expiry.
     * High 03: drops the window ONLY if used == 0, reserved == 0, and no other active/succeeded operation exists on it.
     * Never refunds into a newer window (T19): strictly decrements the allocation's original window_id.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseAllocation(UUID operationId, Instant now) {
        var alloc = lockAllocationByOperation(operationId).orElse(null);
        if (alloc == null || !"RESERVED".equals(alloc.state()) || !"PLAN_WINDOW".equals(alloc.source())
                || alloc.windowId() == null) {
            return;
        }
        lockOwnerMeter(alloc.ownerId(), alloc.meter());
        int updatedAlloc = jdbc.update("""
                UPDATE owner_ai_operation_allocations
                SET state = 'RELEASED', settled_at = ?
                WHERE id = ? AND state = 'RESERVED'
                """, Timestamp.from(now), alloc.id());
        if (updatedAlloc != 1) return;
        UUID windowId = alloc.windowId();
        int updatedWin = jdbc.update("""
                UPDATE owner_ai_quota_windows
                SET reserved = reserved - 1
                WHERE id = ? AND reserved >= 1
                """, windowId);
        if (updatedWin != 1) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        var win = findWindowById(windowId, true).orElse(null);
        if (win != null && win.used() == 0L && win.reserved() == 0L) {
            Boolean hasOtherActiveOrCommitted = jdbc.queryForObject("""
                    SELECT EXISTS(
                        SELECT 1 FROM owner_ai_operation_allocations
                        WHERE window_id = ? AND state IN ('RESERVED', 'COMMITTED')
                    )
                    """, Boolean.class, windowId);
            if (!Boolean.TRUE.equals(hasOtherActiveOrCommitted)) {
                jdbc.update("UPDATE owner_ai_operation_allocations SET window_id = NULL WHERE window_id = ? AND state = 'RELEASED'", windowId);
                jdbc.update("DELETE FROM owner_ai_quota_windows WHERE id = ? AND used = 0 AND reserved = 0", windowId);
            }
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordAlertIfFirst(UUID owner, UUID windowId, AiMeter meter, int thresholdPct) {
        return jdbc.update("""
                INSERT INTO owner_ai_quota_alert_receipts(owner_user_id, window_id, meter, threshold_pct)
                VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, owner, windowId, meter.name(), thresholdPct) == 1;
    }

    public Optional<AllocationRow> findAllocation(UUID operationId) {
        return jdbc.query("""
                SELECT id, owner_user_id, meter, source, window_id, state
                FROM owner_ai_operation_allocations
                WHERE recorded_operation_id = ?
                """, (rs, row) -> new AllocationRow(
                rs.getObject("id", UUID.class),
                rs.getObject("owner_user_id", UUID.class),
                AiMeter.valueOf(rs.getString("meter")),
                rs.getString("source"),
                rs.getObject("window_id", UUID.class),
                rs.getString("state")), operationId).stream().findFirst();
    }

    private Optional<AllocationRow> lockAllocationByOperation(UUID operationId) {
        return jdbc.query("""
                SELECT id, owner_user_id, meter, source, window_id, state
                FROM owner_ai_operation_allocations
                WHERE operation_id = ?
                FOR UPDATE
                """, (rs, row) -> new AllocationRow(
                rs.getObject("id", UUID.class),
                rs.getObject("owner_user_id", UUID.class),
                AiMeter.valueOf(rs.getString("meter")),
                rs.getString("source"),
                rs.getObject("window_id", UUID.class),
                rs.getString("state")), operationId).stream().findFirst();
    }

    private Optional<WindowState> findWindowById(UUID windowId, boolean forUpdate) {
        String sql = """
                SELECT id, owner_user_id, meter, window_start, window_end, used, reserved
                FROM owner_ai_quota_windows
                WHERE id = ?
                """ + (forUpdate ? " FOR UPDATE" : "");
        return jdbc.query(sql, (rs, row) -> new WindowState(
                rs.getObject("id", UUID.class),
                rs.getObject("owner_user_id", UUID.class),
                AiMeter.valueOf(rs.getString("meter")),
                rs.getTimestamp("window_start").toInstant(),
                rs.getTimestamp("window_end").toInstant(),
                rs.getLong("used"),
                rs.getLong("reserved")), windowId).stream().findFirst();
    }
}
