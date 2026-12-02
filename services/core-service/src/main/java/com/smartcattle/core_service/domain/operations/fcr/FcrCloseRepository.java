package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.ChangeKind;
import com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.Close;
import com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.LateChange;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class FcrCloseRepository {
    /** At most this many late changes are listed for one period. */
    static final int MAX_CHANGES = 50;

    private final JdbcTemplate jdbc;

    private static final String SELECT = """
            SELECT c.id, c.period_from, c.period_to, c.fcr, c.total_feed_kg, c.total_gain_kg, c.feed_cost, c.note,
                   c.closed_at, coalesce(u.display_name, u.username) AS closed_by_name
            FROM fcr_period_closes c LEFT JOIN users u ON u.id = c.closed_by
            """;

    private static Close close(ResultSet r, int n) throws SQLException {
        return new Close(r.getObject("id", UUID.class), r.getObject("period_from", LocalDateTime.class),
                r.getObject("period_to", LocalDateTime.class), r.getBigDecimal("fcr"), r.getBigDecimal("total_feed_kg"),
                r.getBigDecimal("total_gain_kg"), r.getBigDecimal("feed_cost"), r.getString("note"),
                r.getTimestamp("closed_at").toInstant(), r.getString("closed_by_name"));
    }

    public Close get(UUID farm, UUID id) {
        return jdbc.query(SELECT + " WHERE c.farm_id=? AND c.id=?", FcrCloseRepository::close, farm, id).getFirst();
    }

    /** The active close of exactly this window. */
    public Optional<Close> active(UUID farm, UUID batch, LocalDateTime from, LocalDateTime to) {
        return jdbc.query(SELECT + """
                 WHERE c.farm_id=? AND c.production_batch_id=? AND c.period_from=? AND c.period_to=? AND c.status='ACTIVE'
                """, FcrCloseRepository::close, farm, batch, from, to).stream().findFirst();
    }

    /** A new close of the window supersedes the one before it (kept for the record). */
    public void supersede(UUID farm, UUID batch, LocalDateTime from, LocalDateTime to) {
        jdbc.update("""
                UPDATE fcr_period_closes SET status='SUPERSEDED', superseded_at=now()
                WHERE farm_id=? AND production_batch_id=? AND period_from=? AND period_to=? AND status='ACTIVE'
                """, farm, batch, from, to);
    }

    public void insert(UUID id, UUID farm, UUID batch, LocalDateTime from, LocalDateTime to, BigDecimal fcr,
                       BigDecimal feedKg, BigDecimal gainKg, BigDecimal feedCost, String note, UUID actor) {
        jdbc.update("""
                INSERT INTO fcr_period_closes(id,farm_id,production_batch_id,period_from,period_to,fcr,total_feed_kg,
                    total_gain_kg,feed_cost,note,closed_by) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """, id, farm, batch, from, to, fcr, feedKg, gainKg, feedCost, note, actor);
    }

    /** What the lot's active feed logs in [from, to) cost. */
    public BigDecimal feedCost(UUID farm, UUID batch, LocalDateTime from, LocalDateTime to) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(cost_amount), 0) FROM daily_feed_logs
                WHERE farm_id=? AND production_batch_id=? AND status='ACTIVE' AND fed_at>=? AND fed_at<?
                """, BigDecimal.class, farm, batch, from, to);
    }

    /**
     * Feed logs of the lot fed in [from, to) that were booked or cancelled after {@code closedAt}, oldest first: a
     * replacement counts once (REPRICED), not also as the voiding of the log it replaced.
     */
    public List<LateChange> lateChanges(UUID farm, UUID batch, LocalDateTime from, LocalDateTime to, Instant closedAt) {
        Timestamp after = Timestamp.from(closedAt);
        return jdbc.query("""
                SELECT * FROM (
                  SELECT CASE WHEN l.predecessor_id IS NULL THEN 'ADDED' ELSE 'REPRICED' END AS kind, l.id, l.fed_at,
                         l.quantity_kg, l.cost_amount, l.created_at AS at, coalesce(u.display_name, u.username) AS who,
                         l.replacement_reason AS reason
                  FROM daily_feed_logs l LEFT JOIN users u ON u.id = l.created_by
                  WHERE l.farm_id=? AND l.production_batch_id=? AND l.fed_at>=? AND l.fed_at<? AND l.created_at>?
                  UNION ALL
                  SELECT 'VOIDED', l.id, l.fed_at, l.quantity_kg, l.cost_amount, l.voided_at,
                         coalesce(u.display_name, u.username), l.void_reason
                  FROM daily_feed_logs l LEFT JOIN users u ON u.id = l.voided_by
                  WHERE l.farm_id=? AND l.production_batch_id=? AND l.fed_at>=? AND l.fed_at<? AND l.voided_at>?
                    AND NOT EXISTS (SELECT 1 FROM daily_feed_logs s WHERE s.farm_id=l.farm_id AND s.predecessor_id=l.id)
                ) c ORDER BY at, id LIMIT ?
                """, (r, n) -> new LateChange(ChangeKind.valueOf(r.getString("kind")), r.getObject("id", UUID.class),
                        r.getObject("fed_at", LocalDateTime.class), r.getBigDecimal("quantity_kg"),
                        r.getBigDecimal("cost_amount"), r.getTimestamp("at").toInstant(), r.getString("who"),
                        r.getString("reason")),
                farm, batch, from, to, after, farm, batch, from, to, after, MAX_CHANGES);
    }
}
