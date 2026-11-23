package com.smartcattle.core_service.domain.cattle.repository;

import com.smartcattle.core_service.domain.cattle.dto.EarTagDtos.Tag;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class EarTagRepository {
    private final JdbcTemplate jdbc;

    /** Every tag of the farm with its state read from the herd and the intakes holding tags, by code. */
    public List<Tag> list(UUID farm) {
        return jdbc.query("""
                SELECT t.id, t.code, t.created_at, t.lost_at, t.lost_note, t.fell_at, t.fell_note, c.id AS cattle_id,
                    coalesce(b.name, hb.name) AS barn_name, p.name AS lot_name, h.work_task_id, h.title, h.weight_kg, h.healthy,
                    CASE WHEN t.lost_at IS NOT NULL THEN 'LOST'
                         WHEN c.status='ACTIVE' AND t.fell_at IS NOT NULL THEN 'NEEDS_REPLACEMENT'
                         WHEN c.status='ACTIVE' THEN 'ON_CATTLE'
                         WHEN c.id IS NOT NULL THEN 'LEFT'
                         WHEN h.work_task_id IS NOT NULL THEN 'ISSUING'
                         ELSE 'FREE' END AS state,
                    CASE WHEN c.id IS NOT NULL OR h.work_task_id IS NULL THEN NULL
                         WHEN h.review_state='SUBMITTED' THEN 'REVIEW'
                         WHEN h.recorded_at IS NOT NULL THEN 'RECORDED' ELSE 'WAITING' END AS step
                FROM ear_tags t
                LEFT JOIN LATERAL (SELECT x.id, x.status, x.barn_id, x.production_batch_id FROM cattle x
                    WHERE x.farm_id=t.farm_id AND x.code=t.code AND x.deleted_at IS NULL
                    ORDER BY (x.status='ACTIVE') DESC, x.created_at DESC LIMIT 1) c ON true
                LEFT JOIN LATERAL (SELECT o.work_task_id, w.title, l.recorded_at, l.weight_kg, l.healthy, l.barn_id, s.review_state
                    FROM intake_order_lines l JOIN intake_orders o ON o.id=l.order_id
                    JOIN work_tasks w ON w.farm_id=o.farm_id AND w.id=o.work_task_id
                    LEFT JOIN work_task_specs s ON s.work_task_id=w.id
                    WHERE l.farm_id=t.farm_id AND l.ear_tag_code=t.code AND l.cattle_id IS NULL AND w.status<>'CANCELLED'
                    ORDER BY o.created_at DESC LIMIT 1) h ON c.id IS NULL
                LEFT JOIN barns b ON b.farm_id=t.farm_id AND b.id=c.barn_id
                LEFT JOIN production_batches p ON p.farm_id=t.farm_id AND p.id=c.production_batch_id
                LEFT JOIN barns hb ON hb.farm_id=t.farm_id AND hb.id=h.barn_id AND h.recorded_at IS NOT NULL
                WHERE t.farm_id=? ORDER BY t.code
                """, (r, n) -> new Tag(r.getObject("id", UUID.class), r.getString("code"), r.getString("state"), r.getString("step"),
                r.getObject("cattle_id", UUID.class), r.getString("barn_name"), r.getString("lot_name"), instant(r.getTimestamp("created_at")),
                instant(r.getTimestamp("lost_at")), r.getString("lost_note"), instant(r.getTimestamp("fell_at")), r.getString("fell_note"),
                r.getObject("work_task_id", UUID.class), r.getString("title"), r.getBigDecimal("weight_kg"), (Boolean) r.getObject("healthy")), farm);
    }

    /** Which of these codes the farm already knows: a tag of its stock, or a cow of its herd (also one gone or removed). */
    public List<String> known(UUID farm, List<String> codes) {
        if (codes.isEmpty()) return List.of();
        String marks = String.join(",", codes.stream().map(c -> "?").toList());
        var args = new java.util.ArrayList<Object>();
        args.add(farm); args.addAll(codes); args.add(farm); args.addAll(codes);
        return jdbc.queryForList("SELECT code FROM ear_tags WHERE farm_id=? AND code IN (" + marks + ")"
                + " UNION SELECT code FROM cattle WHERE farm_id=? AND code IN (" + marks + ")", String.class, args.toArray());
    }

    /** How many of these codes were new to the stock. */
    public int add(UUID farm, List<String> codes, UUID actor) {
        int added = 0;
        for (String code : codes)
            added += jdbc.update("INSERT INTO ear_tags(id,farm_id,code,created_by) VALUES (?,?,?,?) ON CONFLICT (farm_id,code) DO NOTHING",
                    UUID.randomUUID(), farm, code, actor);
        return added;
    }

    public void lose(UUID farm, UUID id, String note) {
        jdbc.update("UPDATE ear_tags SET lost_at=now(), lost_note=? WHERE farm_id=? AND id=?", note, farm, id);
    }

    public void fell(UUID farm, UUID id, String note, UUID actor) {
        jdbc.update("UPDATE ear_tags SET fell_at=now(), fell_note=?, fell_by=? WHERE farm_id=? AND id=?", note, actor, farm, id);
    }

    /** The cow wears its tag again, with the same number. */
    public void retagged(UUID farm, UUID id) {
        jdbc.update("UPDATE ear_tags SET fell_at=NULL, fell_note=NULL, fell_by=NULL WHERE farm_id=? AND id=?", farm, id);
    }

    private static java.time.Instant instant(Timestamp t) { return t == null ? null : t.toInstant(); }
}
