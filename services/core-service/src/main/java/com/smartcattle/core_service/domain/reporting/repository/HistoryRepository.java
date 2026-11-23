package com.smartcattle.core_service.domain.reporting.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Raw lines of a cow's or a lot's history; the service words them. */
@Repository
@RequiredArgsConstructor
public class HistoryRepository {
    private final JdbcTemplate jdbc;

    /** One line: its kind, time, two numbers, two texts, who recorded it, and the cow it is about. */
    public record Row(String kind, LocalDateTime at, BigDecimal n1, BigDecimal n2, String t1, String t2, String by, UUID cattle, String code) {}

    private static final RowMapper<Row> ROW = (r, n) -> new Row(r.getString("k"), r.getObject("at", LocalDateTime.class),
            r.getBigDecimal("n1"), r.getBigDecimal("n2"), r.getString("t1"), r.getString("t2"), r.getString("by_name"),
            r.getObject("cattle_id", UUID.class), r.getString("code"));

    private static final String WHO = "coalesce(nullif(u.display_name, ''), u.username)";

    /**
     * A health or weight line written when the owner accepted a "Cập nhật thông số" (V168): the readings' own line
     * (READINGS) shows it whole, so it is not shown again on its own. Acceptance writes them for the readings' cow at
     * the time they were measured.
     */
    private static final String FROM_CHECK = """
            EXISTS (SELECT 1 FROM work_task_readings rd WHERE rd.farm_id=:f AND rd.cattle_id=%1$s AND rd.state='ACCEPTED'
              AND rd.measured_at=%2$s)""";

    /**
     * A worker's "Cập nhật thông số" the owner accepted, whole: when, the numbers, the condition (Khoẻ, or the signs as
     * the record words them), the note, the AI's surest read of the skin (LSD first) and how many photos went with it.
     */
    public record Check(UUID task, LocalDateTime at, BigDecimal temperature, BigDecimal weightKg, Boolean healthy, String seen,
                        String note, String aiLabel, BigDecimal aiConfidence, int photos, String by, UUID cattle, String code) {}

    private static final String CHECKS = """
            SELECT rd.work_task_id, rd.measured_at, rd.temperature, rd.weight_kg, rd.healthy, rd.note,
                   (SELECT regexp_replace(h.symptoms, '^Cập nhật thông số( khẩn)?: ', '') FROM health_records h
                     WHERE h.farm_id=rd.farm_id AND h.cattle_id=rd.cattle_id AND h.observed_at=rd.measured_at
                       AND h.symptoms LIKE 'Cập nhật thông số%%' ORDER BY h.created_at LIMIT 1) AS seen,
                   ai.predicted_label, ai.confidence,
                   (SELECT count(*) FROM diagnosis_records d WHERE d.farm_id=rd.farm_id AND d.work_task_id=rd.work_task_id)
                     + (SELECT count(*) FROM work_task_evidence_file_links l JOIN work_task_evidence_files f ON f.id=l.evidence_file_id
                        WHERE f.farm_id=rd.farm_id AND f.work_task_id=rd.work_task_id AND f.evidence_index=0) AS photos,
                   %1$s AS by_name, rd.cattle_id, c.code
            FROM work_task_readings rd JOIN cattle c ON c.id=rd.cattle_id
            JOIN work_task_specs sp ON sp.farm_id=rd.farm_id AND sp.work_task_id=rd.work_task_id
            LEFT JOIN users u ON u.id=sp.handed_in_by
            LEFT JOIN LATERAL (SELECT d.predicted_label, d.confidence FROM diagnosis_records d
                WHERE d.farm_id=rd.farm_id AND d.work_task_id=rd.work_task_id
                ORDER BY d.predicted_label='LSD' DESC, d.confidence DESC LIMIT 1) ai ON true
            WHERE rd.farm_id=? AND rd.state='ACCEPTED' AND %2$s
            ORDER BY rd.measured_at DESC LIMIT 500
            """;

    private static final RowMapper<Check> CHECK = (r, n) -> new Check(r.getObject("work_task_id", UUID.class),
            r.getObject("measured_at", LocalDateTime.class), r.getBigDecimal("temperature"), r.getBigDecimal("weight_kg"),
            (Boolean) r.getObject("healthy"), r.getString("seen"), r.getString("note"), r.getString("predicted_label"),
            r.getBigDecimal("confidence"), r.getInt("photos"), r.getString("by_name"), r.getObject("cattle_id", UUID.class),
            r.getString("code"));

    /**
     * How the cow came in, as one line: when it was recorded (the intake's cow, else its entry day), its weight,
     * temperature and condition (as the intake's health line words it), the barn and first lot it went into, where it
     * came from, what it cost, who recorded it, and the intake's work (its photos).
     */
    public record Came(LocalDateTime at, BigDecimal weightKg, BigDecimal temperature, Boolean healthy, String seen, BigDecimal price,
                       String source, String barnName, String lotName, String by, UUID task, UUID cattle, String code) {}

    public java.util.Optional<Came> cowIntake(UUID farm, UUID cattle) {
        return jdbc.query("""
                SELECT coalesce(date_trunc('second', l.recorded_at), i.entry_date::timestamp) AS at, i.initial_weight_kg, l.temperature,
                       l.healthy,
                       (SELECT regexp_replace(h.symptoms, '^Khám lúc nhập: ', '') FROM health_records h
                         WHERE h.farm_id=i.farm_id AND h.cattle_id=i.cattle_id AND h.symptoms LIKE 'Khám lúc nhập%%'
                         ORDER BY h.created_at LIMIT 1) AS seen,
                       i.purchase_price, i.source, b.name AS barn_name,
                       (SELECT pb.name FROM cattle_batch_memberships m JOIN production_batches pb ON pb.farm_id=m.farm_id
                           AND pb.id=m.production_batch_id WHERE m.farm_id=i.farm_id AND m.cattle_id=i.cattle_id
                         ORDER BY m.effective_from LIMIT 1) AS lot_name,
                       coalesce(nullif(ur.display_name, ''), ur.username, nullif(uc.display_name, ''), uc.username) AS by_name,
                       o.work_task_id, c.id, c.code
                FROM cattle_intake_records i JOIN cattle c ON c.id=i.cattle_id
                LEFT JOIN intake_order_lines l ON l.farm_id=i.farm_id AND l.cattle_id=i.cattle_id
                LEFT JOIN intake_orders o ON o.id=l.order_id
                LEFT JOIN barns b ON b.farm_id=i.farm_id AND b.id=l.barn_id
                LEFT JOIN users ur ON ur.id=l.recorded_by
                LEFT JOIN users uc ON uc.id=i.created_by
                WHERE i.farm_id=? AND i.cattle_id=?
                """.formatted(), (r, n) -> new Came(r.getObject("at", LocalDateTime.class), r.getBigDecimal("initial_weight_kg"),
                r.getBigDecimal("temperature"), (Boolean) r.getObject("healthy"), r.getString("seen"), r.getBigDecimal("purchase_price"),
                r.getString("source"), r.getString("barn_name"), r.getString("lot_name"), r.getString("by_name"),
                r.getObject("work_task_id", UUID.class), r.getObject("id", UUID.class), r.getString("code")), farm, cattle)
                .stream().findFirst();
    }

    /** The cow's accepted "Cập nhật thông số", newest first. */
    public List<Check> cowChecks(UUID farm, UUID cattle) {
        return jdbc.query(CHECKS.formatted(WHO, "rd.cattle_id=?"), CHECK, farm, cattle);
    }

    /** The lot's: its cows' accepted "Cập nhật thông số" taken while they were in it. */
    public List<Check> lotChecks(UUID farm, UUID lot) {
        return jdbc.query(CHECKS.formatted(WHO, """
                EXISTS (SELECT 1 FROM cattle_batch_memberships m WHERE m.farm_id=rd.farm_id AND m.cattle_id=rd.cattle_id
                  AND m.production_batch_id=? AND rd.measured_at >= m.effective_from
                  AND (m.effective_to IS NULL OR rd.measured_at <= m.effective_to))"""), CHECK, farm, lot);
    }

    public boolean cattleExists(UUID farm, UUID cattle) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM cattle WHERE farm_id=? AND id=? AND deleted_at IS NULL)", Boolean.class, farm, cattle));
    }

    public boolean lotExists(UUID farm, UUID lot) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM production_batches WHERE farm_id=? AND id=?)", Boolean.class, farm, lot));
    }

    /** Everything recorded on one cow. */
    public List<Row> cow(UUID farm, UUID cattle) {
        String sql = """
                SELECT * FROM (
                -- The intake (its own line, INTAKE) tells the lot the cow first went into.
                SELECT 'JOIN' k, m.effective_from at, NULL::numeric n1, NULL::numeric n2, pb.name t1, NULL t2, NULL by_name
                  FROM cattle_batch_memberships m JOIN production_batches pb ON pb.farm_id=m.farm_id AND pb.id=m.production_batch_id
                  WHERE m.farm_id=:f AND m.cattle_id=:c
                    AND NOT (EXISTS (SELECT 1 FROM cattle_intake_records i WHERE i.farm_id=m.farm_id AND i.cattle_id=m.cattle_id)
                      AND m.effective_from=(SELECT min(x.effective_from) FROM cattle_batch_memberships x
                          WHERE x.farm_id=m.farm_id AND x.cattle_id=m.cattle_id))
                UNION ALL SELECT 'LEAVE', m.effective_to, NULL, NULL, pb.name, NULL, NULL
                  FROM cattle_batch_memberships m JOIN production_batches pb ON pb.farm_id=m.farm_id AND pb.id=m.production_batch_id
                  WHERE m.farm_id=:f AND m.cattle_id=:c AND m.effective_to IS NOT NULL
                    AND NOT EXISTS (SELECT 1 FROM cattle_sale_items si WHERE si.farm_id=m.farm_id AND si.cattle_id=m.cattle_id)
                    AND NOT EXISTS (SELECT 1 FROM cattle_exit_records x WHERE x.farm_id=m.farm_id AND x.cattle_id=m.cattle_id)
                UNION ALL SELECT 'WEIGH', g.measured_at, g.weight_kg, NULL, g.note, NULL, %1$s
                  FROM growth_records g LEFT JOIN users u ON u.id=g.created_by WHERE g.farm_id=:f AND g.cattle_id=:c
                    AND NOT %2$s
                -- A check without signs is a measurement, also when it joins an open case as a follow-up reading.
                UNION ALL SELECT CASE WHEN coalesce(cardinality(h.signs), 0)=0 AND h.symptoms LIKE 'Đo nhiệt%%' THEN 'TEMP' ELSE 'REPORT' END,
                    h.observed_at, h.temperature, NULL, h.symptoms, h.severity, %1$s
                  FROM health_records h LEFT JOIN users u ON u.id=h.created_by WHERE h.farm_id=:f AND h.cattle_id=:c AND h.record_status='ACTIVE'
                    AND NOT %3$s AND h.symptoms NOT LIKE 'Khám lúc nhập%%'
                UNION ALL SELECT 'CASE', e.at, NULL, NULL, e.kind, e.note, %1$s
                  FROM health_case_events e JOIN health_cases hc ON hc.farm_id=e.farm_id AND hc.id=e.case_id LEFT JOIN users u ON u.id=e.actor_id
                  -- Readings waiting that opened or joined the case show once, as the check itself.
                  WHERE e.farm_id=:f AND hc.cattle_id=:c AND e.kind NOT IN ('OPENED', 'READINGS')
                UNION ALL SELECT 'TREAT', t.started_at, NULL, NULL, coalesce(t.medication_name, t.condition_description), t.dosage, %1$s
                  FROM treatment_records t LEFT JOIN users u ON u.id=t.created_by WHERE t.farm_id=:f AND t.cattle_id=:c AND t.record_status='ACTIVE'
                UNION ALL SELECT 'VACCINE', v.vaccinated_at, NULL, NULL, v.vaccine_name, v.dosage, %1$s
                  FROM vaccination_records v LEFT JOIN users u ON u.id=v.created_by WHERE v.farm_id=:f AND v.cattle_id=:c AND v.record_status='ACTIVE'
                UNION ALL SELECT 'VACCINE', w.completed_at, NULL, NULL, w.title, 'theo lô', NULL
                  FROM work_tasks w JOIN work_task_specs s ON s.farm_id=w.farm_id AND s.work_task_id=w.id
                  JOIN cattle_batch_memberships m ON m.farm_id=w.farm_id AND m.cattle_id=:c AND m.production_batch_id=s.production_batch_id
                    AND m.effective_from::date <= s.plan_date AND (m.effective_to IS NULL OR m.effective_to::date >= s.plan_date)
                  WHERE w.farm_id=:f AND w.status='COMPLETED' AND s.task_type IN ('vacc', 'deworm')
                    AND NOT EXISTS (SELECT 1 FROM vaccine_deferrals d WHERE d.farm_id=w.farm_id AND d.cattle_id=:c AND d.slot=s.plan_slot AND d.missed_on=s.plan_date)
                UNION ALL SELECT 'VACCINE', w.completed_at, NULL, NULL, w.title, 'tiêm bù', NULL
                  FROM vaccine_deferrals d JOIN work_tasks w ON w.farm_id=d.farm_id AND w.id=d.work_task_id
                  WHERE d.farm_id=:f AND d.cattle_id=:c AND w.status='COMPLETED'
                UNION ALL SELECT 'MOVE', mv.moved_at, NULL, NULL, fb.name, tb.name || ' · ' || mv.reason, %1$s
                  FROM cattle_movement_records mv LEFT JOIN barns fb ON fb.farm_id=mv.farm_id AND fb.id=mv.from_barn_id
                  JOIN barns tb ON tb.farm_id=mv.farm_id AND tb.id=mv.to_barn_id LEFT JOIN users u ON u.id=mv.created_by
                  WHERE mv.farm_id=:f AND mv.cattle_id=:c
                UNION ALL SELECT 'SALE', st.sold_at, si.actual_weight_kg, si.price_per_kg, st.buyer_info, NULL, %1$s
                  FROM cattle_sale_items si JOIN sale_transactions st ON st.farm_id=si.farm_id AND st.id=si.sale_transaction_id
                  LEFT JOIN users u ON u.id=st.confirmed_by WHERE si.farm_id=:f AND si.cattle_id=:c
                UNION ALL SELECT 'EXIT', x.exited_at, NULL, NULL, x.exit_type, x.reason, %1$s
                  FROM cattle_exit_records x LEFT JOIN users u ON u.id=x.confirmed_by WHERE x.farm_id=:f AND x.cattle_id=:c
                ) h(k, at, n1, n2, t1, t2, by_name)
                CROSS JOIN (SELECT ?::uuid AS cattle_id, (SELECT code FROM cattle WHERE id=?::uuid) AS code) cow
                WHERE at IS NOT NULL ORDER BY at DESC, k LIMIT 500
                """.formatted(WHO, "(" + FROM_CHECK.formatted("g.cattle_id", "g.measured_at") + " AND g.note='Cập nhật thông số')",
                "(" + FROM_CHECK.formatted("h.cattle_id", "h.observed_at") + " AND h.symptoms LIKE 'Cập nhật thông số%')");
        return query(sql, farm, cattle, List.of(cattle, cattle));
    }

    /** A lot's history: its cows coming in, weighing days, reports, decisions, vaccines, moves, sales and exits. */
    public List<Row> lot(UUID farm, UUID lot) {
        // A cow's line counts for the lot while the cow was in it.
        String in = """
                EXISTS (SELECT 1 FROM cattle_batch_memberships m WHERE m.farm_id=:f AND m.cattle_id=%1$s AND m.production_batch_id=:l
                  AND %2$s >= m.effective_from AND (m.effective_to IS NULL OR %2$s <= m.effective_to))""";
        String sql = """
                SELECT h.*, c.code FROM (
                SELECT 'JOIN' k, min(m.effective_from) at, count(*)::numeric n1, NULL::numeric n2, NULL t1, NULL t2, NULL by_name, NULL::uuid cattle_id
                  FROM cattle_batch_memberships m WHERE m.farm_id=:f AND m.production_batch_id=:l GROUP BY m.effective_from::date
                UNION ALL SELECT 'WEIGH', min(g.measured_at), count(*), round(avg(g.weight_kg), 1), NULL, NULL, NULL, NULL
                  FROM growth_records g WHERE g.farm_id=:f AND %3$s AND NOT %10$s GROUP BY g.measured_at::date
                UNION ALL SELECT CASE WHEN coalesce(cardinality(h.signs), 0)=0 AND h.symptoms LIKE 'Đo nhiệt%%' THEN 'TEMP' ELSE 'REPORT' END,
                    h.observed_at, h.temperature, NULL, h.symptoms, h.severity, %5$s, h.cattle_id
                  FROM health_records h LEFT JOIN users u ON u.id=h.created_by
                  WHERE h.farm_id=:f AND h.record_status='ACTIVE' AND %4$s AND NOT (h.case_id IS NULL AND coalesce(cardinality(h.signs), 0)=0 AND h.symptoms LIKE 'Đo nhiệt%%') AND NOT %11$s AND h.symptoms NOT LIKE 'Khám lúc nhập%%'
                UNION ALL SELECT 'CASE', e.at, NULL, NULL, e.kind, e.note, %5$s, hc.cattle_id
                  FROM health_case_events e JOIN health_cases hc ON hc.farm_id=e.farm_id AND hc.id=e.case_id LEFT JOIN users u ON u.id=e.actor_id
                  WHERE e.farm_id=:f AND e.kind IN ('TREAT', 'WATCH', 'RECOVERED', 'NOT_SICK', 'CULLED', 'SEPARATED', 'RETURNED') AND %6$s
                UNION ALL SELECT 'VACCINE', w.completed_at, NULL, NULL, w.title, w.description, NULL, NULL
                  FROM work_tasks w JOIN work_task_specs s ON s.farm_id=w.farm_id AND s.work_task_id=w.id
                  WHERE w.farm_id=:f AND s.production_batch_id=:l AND w.status='COMPLETED' AND s.task_type IN ('vacc', 'deworm')
                UNION ALL SELECT 'MOVE', mv.moved_at, NULL, NULL, fb.name, tb.name || ' · ' || mv.reason, %5$s, mv.cattle_id
                  FROM cattle_movement_records mv LEFT JOIN barns fb ON fb.farm_id=mv.farm_id AND fb.id=mv.from_barn_id
                  JOIN barns tb ON tb.farm_id=mv.farm_id AND tb.id=mv.to_barn_id LEFT JOIN users u ON u.id=mv.created_by
                  WHERE mv.farm_id=:f AND %7$s
                UNION ALL SELECT 'SALE', st.sold_at, count(*), round(sum(si.amount) / sum(si.actual_weight_kg)), st.buyer_info,
                    round(avg(si.actual_weight_kg), 1)::text, NULL, NULL
                  FROM cattle_sale_items si JOIN sale_transactions st ON st.farm_id=si.farm_id AND st.id=si.sale_transaction_id
                  WHERE si.farm_id=:f AND %8$s GROUP BY st.id, st.sold_at, st.buyer_info
                UNION ALL SELECT 'EXIT', x.exited_at, NULL, NULL, x.exit_type, x.reason, %5$s, x.cattle_id
                  FROM cattle_exit_records x LEFT JOIN users u ON u.id=x.confirmed_by WHERE x.farm_id=:f AND %9$s
                ) h LEFT JOIN cattle c ON c.id=h.cattle_id
                WHERE h.at IS NOT NULL ORDER BY h.at DESC, h.k LIMIT 500
                """.formatted("", "", in.formatted("g.cattle_id", "g.measured_at"), in.formatted("h.cattle_id", "h.observed_at"), WHO,
                in.formatted("hc.cattle_id", "e.at"), in.formatted("mv.cattle_id", "mv.moved_at"), in.formatted("si.cattle_id", "st.sold_at"),
                in.formatted("x.cattle_id", "x.exited_at"),
                "(" + FROM_CHECK.formatted("g.cattle_id", "g.measured_at") + " AND g.note='Cập nhật thông số')",
                "(" + FROM_CHECK.formatted("h.cattle_id", "h.observed_at") + " AND h.symptoms LIKE 'Cập nhật thông số%')");
        return query(sql, farm, lot, List.of());
    }

    /** Binds :f (farm) and :l/:c (the lot or cow) in order of appearance, then the extra arguments. */
    private List<Row> query(String sql, UUID farm, UUID subject, List<Object> extra) {
        var args = new java.util.ArrayList<Object>();
        var m = java.util.regex.Pattern.compile(":(f|l|c)\\b").matcher(sql);
        var out = new StringBuilder();
        while (m.find()) {
            args.add(m.group(1).equals("f") ? farm : subject);
            m.appendReplacement(out, "?");
        }
        m.appendTail(out);
        // the cow's CROSS JOIN placeholders come last in the text
        String text = out.toString();
        var all = new java.util.ArrayList<Object>(args);
        all.addAll(extra);
        return jdbc.query(text, ROW, all.toArray());
    }
}
