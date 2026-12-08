package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.domain.catalog.repository.CatalogRepository;
import com.smartcattle.core_service.domain.reporting.dto.BarnOverviewDtos.AttentionCattle;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnLayout;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read model for the barn overview. Every query is scoped by farm; local timestamps follow the business zone. */
@Repository
@RequiredArgsConstructor
public class BarnOverviewRepository {
    private final JdbcTemplate jdbc;

    private static final String ACTIVE_CATTLE = "c.status='ACTIVE' AND c.deleted_at IS NULL";

    public record BarnRow(UUID id, String name, BarnStatus status, int capacity, String description, long occupancy,
            BarnLayout layout, UUID lotId, boolean intakePending) { }
    public record AttentionRow(UUID barnId, AttentionCattle cattle) { }
    public record Cases(long total, long severe) { }
    public record Weight(BigDecimal average, LocalDateTime lastWeighedAt) { }
    public record Gain(LocalDate day, BigDecimal kgPerDay) { }

    public List<BarnRow> barns(UUID farm) {
        return jdbc.query("""
                SELECT b.*, p.id AS lot_id,
                  EXISTS(SELECT 1 FROM pending_intake_barns i WHERE i.farm_id=b.farm_id AND i.barn_id=b.id) AS intake_pending,
                  (SELECT count(*) FROM cattle c WHERE c.farm_id=b.farm_id AND c.barn_id=b.id AND %s) occupancy
                FROM barns b
                LEFT JOIN lot_barns lb ON lb.farm_id=b.farm_id AND lb.barn_id=b.id
                LEFT JOIN production_batches p ON p.farm_id=lb.farm_id AND p.id=lb.production_batch_id AND p.status='ACTIVE'
                WHERE b.farm_id=? ORDER BY b.created_at,b.id
                """.formatted(ACTIVE_CATTLE), (r, n) -> new BarnRow(r.getObject("id", UUID.class), r.getString("name"),
                BarnStatus.valueOf(r.getString("status")), r.getInt("capacity"), r.getString("description"),
                r.getLong("occupancy"), CatalogRepository.layout(r), r.getObject("lot_id", UUID.class),
                r.getBoolean("intake_pending")), farm);
    }

    /**
     * Active cattle with a MODERATE/SEVERE record or pending illness/urgent readings in [from, to), worst first,
     * then by code; only open cases count. {@code awaiting} is true while the case or its pending readings still await
     * the owner's decision.
     */
    public List<AttentionRow> attention(UUID farm, LocalDateTime from, LocalDateTime to) {
        return jdbc.query("""
                WITH flagged AS (
                  SELECT c.id, c.code, c.barn_id, c.slot_no,
                         (h.severity = 'SEVERE') AS severe,
                         (v.status IN ('SUSPECTED', 'REVIEW') OR EXISTS (
                           SELECT 1 FROM work_task_readings w
                           WHERE w.farm_id = v.farm_id AND w.case_id = v.id AND w.state = 'PENDING'
                         )) AS awaiting
                  FROM health_records h
                  JOIN health_cases v ON v.farm_id = h.farm_id AND v.id = h.case_id AND v.status <> 'CLOSED'
                  JOIN cattle c ON c.farm_id = h.farm_id AND c.id = h.cattle_id
                  WHERE h.farm_id = ? AND h.record_status = 'ACTIVE' AND h.observed_at >= ? AND h.observed_at < ?
                    AND h.severity IN ('MODERATE', 'SEVERE') AND %s
                  UNION ALL
                  SELECT c.id, c.code, c.barn_id, c.slot_no,
                         (w.urgency = 'URGENT' OR v.severity = 'SEVERE') AS severe,
                         true AS awaiting
                  FROM work_task_readings w
                  JOIN health_cases v ON v.farm_id = w.farm_id AND v.id = w.case_id AND v.status <> 'CLOSED'
                  JOIN cattle c ON c.farm_id = w.farm_id AND c.id = w.cattle_id
                  WHERE w.farm_id = ? AND w.state = 'PENDING' AND w.measured_at >= ? AND w.measured_at < ?
                    AND %s
                )
                SELECT id, code, barn_id, slot_no,
                       bool_or(severe) AS severe,
                       bool_or(awaiting) AS awaiting
                FROM flagged
                GROUP BY id, code, barn_id, slot_no
                ORDER BY bool_or(severe) DESC, bool_or(awaiting) DESC, code
                """.formatted(ACTIVE_CATTLE, ACTIVE_CATTLE), (r, n) -> new AttentionRow(r.getObject("barn_id", UUID.class),
                new AttentionCattle(r.getObject("id", UUID.class), r.getString("code"),
                        r.getBoolean("severe") ? Severity.SEVERE : Severity.MODERATE,
                        r.getObject("slot_no", Integer.class), r.getBoolean("awaiting"))),
                farm, from, to, farm, from, to);
    }

    public Map<UUID, Cases> cases(UUID farm, LocalDateTime from, LocalDateTime to) {
        Map<UUID, Cases> out = new HashMap<>();
        jdbc.query("""
                WITH records AS (
                  SELECT c.barn_id, (h.severity = 'SEVERE') AS severe
                  FROM health_records h JOIN cattle c ON c.farm_id = h.farm_id AND c.id = h.cattle_id
                  WHERE h.farm_id = ? AND h.record_status = 'ACTIVE' AND h.observed_at >= ? AND h.observed_at < ?
                    AND c.barn_id IS NOT NULL AND %s
                    AND EXISTS (SELECT 1 FROM health_cases v WHERE v.farm_id = h.farm_id AND v.id = h.case_id AND v.status <> 'CLOSED')
                  UNION ALL
                  SELECT c.barn_id, bool_or(w.urgency = 'URGENT' OR v.severity = 'SEVERE') AS severe
                  FROM work_task_readings w
                  JOIN health_cases v ON v.farm_id = w.farm_id AND v.id = w.case_id AND v.status <> 'CLOSED'
                  JOIN cattle c ON c.farm_id = w.farm_id AND c.id = w.cattle_id
                  WHERE w.farm_id = ? AND w.state = 'PENDING' AND w.measured_at >= ? AND w.measured_at < ?
                    AND c.barn_id IS NOT NULL AND %s
                    AND NOT EXISTS (
                      SELECT 1 FROM health_records h
                      WHERE h.farm_id = v.farm_id AND h.case_id = v.id AND h.record_status = 'ACTIVE'
                        AND h.observed_at >= ? AND h.observed_at < ?
                    )
                  GROUP BY c.barn_id, v.id
                )
                SELECT barn_id, count(*) total, count(*) FILTER (WHERE severe) severe
                FROM records
                GROUP BY barn_id
                """.formatted(ACTIVE_CATTLE, ACTIVE_CATTLE), r -> {
            out.put(r.getObject("barn_id", UUID.class), new Cases(r.getLong("total"), r.getLong("severe")));
        }, farm, from, to, farm, from, to, from, to);
        return out;
    }

    /** Mean of each animal's latest weigh-in (intake weight when never weighed), and the latest weigh-in time. */
    public Map<UUID, Weight> weights(UUID farm) {
        Map<UUID, Weight> out = new HashMap<>();
        jdbc.query("""
                SELECT c.barn_id,round(avg(coalesce(g.weight_kg,i.initial_weight_kg)),1) average,max(g.measured_at) last_weighed
                FROM cattle c
                LEFT JOIN LATERAL (SELECT x.weight_kg,x.measured_at FROM growth_records x
                    WHERE x.farm_id=c.farm_id AND x.cattle_id=c.id ORDER BY x.measured_at DESC LIMIT 1) g ON true
                LEFT JOIN cattle_intake_records i ON i.farm_id=c.farm_id AND i.cattle_id=c.id
                WHERE c.farm_id=? AND c.barn_id IS NOT NULL AND %s
                GROUP BY c.barn_id
                """.formatted(ACTIVE_CATTLE), r -> {
            out.put(r.getObject("barn_id", UUID.class),
                    new Weight(r.getBigDecimal("average"), r.getObject("last_weighed", LocalDateTime.class)));
        }, farm);
        return out;
    }

    /**
     * Unfinished tasks in [from, to) per barn: active {@code work_tasks} (linked via lot, target cattle, destination
     * barn, health case, or legacy schedule) plus legacy {@code care_schedules} not already backed by a work task.
     */
    public Map<UUID, Long> careDue(UUID farm, LocalDateTime from, LocalDateTime to) {
        Map<UUID, Long> out = new HashMap<>();
        jdbc.query("""
                WITH today_tasks AS (
                  SELECT t.id, t.farm_id, t.care_schedule_id, t.feeding_schedule_id
                  FROM work_tasks t
                  WHERE t.farm_id = ?
                    AND t.status IN ('PLANNED', 'IN_PROGRESS')
                    AND coalesce(t.scheduled_at, t.due_at) >= ?
                    AND coalesce(t.scheduled_at, t.due_at) < ?
                ),
                task_barns AS (
                  SELECT DISTINCT c.barn_id, t.id AS item_id
                  FROM today_tasks t
                  JOIN work_task_specs s ON s.farm_id = t.farm_id AND s.work_task_id = t.id AND s.production_batch_id IS NOT NULL
                  JOIN cattle c ON c.farm_id = t.farm_id AND c.production_batch_id = s.production_batch_id
                    AND c.barn_id IS NOT NULL AND %s
                  UNION
                  SELECT DISTINCT c.barn_id, t.id AS item_id
                  FROM today_tasks t
                  JOIN work_task_targets tgt ON tgt.farm_id = t.farm_id AND tgt.work_task_id = t.id
                  JOIN cattle c ON c.farm_id = t.farm_id AND c.id = tgt.cattle_id
                    AND c.barn_id IS NOT NULL AND %s
                  UNION
                  SELECT DISTINCT s.to_barn_id AS barn_id, t.id AS item_id
                  FROM today_tasks t
                  JOIN work_task_specs s ON s.farm_id = t.farm_id AND s.work_task_id = t.id AND s.to_barn_id IS NOT NULL
                  UNION
                  SELECT DISTINCT c.barn_id, t.id AS item_id
                  FROM today_tasks t
                  JOIN work_task_specs s ON s.farm_id = t.farm_id AND s.work_task_id = t.id AND s.case_id IS NOT NULL
                  JOIN health_cases v ON v.farm_id = t.farm_id AND v.id = s.case_id
                  JOIN cattle c ON c.farm_id = t.farm_id AND c.id = v.cattle_id
                    AND c.barn_id IS NOT NULL AND %s
                  UNION
                  SELECT DISTINCT coalesce(cs.barn_id, c.barn_id) AS barn_id, t.id AS item_id
                  FROM today_tasks t
                  JOIN care_schedules cs ON cs.farm_id = t.farm_id AND cs.id = t.care_schedule_id
                  LEFT JOIN cattle c ON c.farm_id = cs.farm_id AND c.id = cs.cattle_id AND %s
                  WHERE coalesce(cs.barn_id, c.barn_id) IS NOT NULL
                  UNION
                  SELECT DISTINCT fs.barn_id, t.id AS item_id
                  FROM today_tasks t
                  JOIN feeding_schedules fs ON fs.farm_id = t.farm_id AND fs.id = t.feeding_schedule_id
                  WHERE fs.barn_id IS NOT NULL
                ),
                legacy_care AS (
                  SELECT coalesce(s.barn_id, c.barn_id) AS barn_id, s.id AS item_id
                  FROM care_schedules s
                  LEFT JOIN cattle c ON c.farm_id = s.farm_id AND c.id = s.cattle_id
                  WHERE s.farm_id = ? AND s.scheduled_at >= ? AND s.scheduled_at < ?
                    AND s.status IN ('PLANNED', 'IN_PROGRESS')
                    AND (s.cattle_id IS NULL OR (%s))
                    AND coalesce(s.barn_id, c.barn_id) IS NOT NULL
                    AND NOT EXISTS (
                      SELECT 1 FROM work_tasks wt WHERE wt.farm_id = s.farm_id AND wt.care_schedule_id = s.id
                    )
                )
                SELECT barn_id, count(*) AS due
                FROM (
                  SELECT barn_id, item_id FROM task_barns
                  UNION ALL
                  SELECT barn_id, item_id FROM legacy_care
                ) combined
                GROUP BY barn_id
                """.formatted(ACTIVE_CATTLE, ACTIVE_CATTLE, ACTIVE_CATTLE, ACTIVE_CATTLE, ACTIVE_CATTLE), r -> {
            UUID barn = r.getObject("barn_id", UUID.class);
            if (barn != null) out.put(barn, r.getLong("due"));
        }, farm, from, to, farm, from, to);
        return out;
    }

    public long unassignedCount(UUID farm) {
        return jdbc.queryForObject("SELECT count(*) FROM cattle c WHERE c.farm_id=? AND c.barn_id IS NULL AND " + ACTIVE_CATTLE,
                Long.class, farm);
    }

    public List<String> unassignedCodes(UUID farm, int limit) {
        return jdbc.queryForList("SELECT c.code FROM cattle c WHERE c.farm_id=? AND c.barn_id IS NULL AND " + ACTIVE_CATTLE
                + " ORDER BY c.code LIMIT ?", String.class, farm, limit);
    }

    /** Mean over animals weighed on at least two different days in [from, to) of (last - first) / days. */
    public BigDecimal dailyGain(UUID farm, LocalDateTime from, LocalDateTime to) {
        return jdbc.queryForObject("""
                WITH w AS (
                  SELECT g.cattle_id,g.measured_at,g.weight_kg,
                    row_number() OVER (PARTITION BY g.cattle_id ORDER BY g.measured_at) first_rank,
                    row_number() OVER (PARTITION BY g.cattle_id ORDER BY g.measured_at DESC) last_rank
                  FROM growth_records g JOIN cattle c ON c.farm_id=g.farm_id AND c.id=g.cattle_id AND c.deleted_at IS NULL
                  WHERE g.farm_id=? AND g.measured_at>=? AND g.measured_at<?)
                SELECT round(avg((l.weight_kg-f.weight_kg)/(l.measured_at::date-f.measured_at::date)),2)
                FROM w f JOIN w l ON l.cattle_id=f.cattle_id AND f.first_rank=1 AND l.last_rank=1
                WHERE l.measured_at::date>f.measured_at::date
                """, BigDecimal.class, farm, from, to);
    }

    /**
     * Gain of each weigh-in in [from, to) against the animal's previous weigh-in or intake, as the cattle growth
     * history computes it; a same-day predecessor gives no value.
     */
    public List<Gain> weighInGains(UUID farm, LocalDateTime from, LocalDateTime to) {
        List<Gain> out = new ArrayList<>();
        jdbc.query("""
                SELECT g.measured_at::date measured_day,
                  CASE WHEN g.measured_at::date > p.at::date THEN (g.weight_kg-p.weight)/(g.measured_at::date-p.at::date) END gain
                FROM growth_records g JOIN cattle c ON c.farm_id=g.farm_id AND c.id=g.cattle_id AND c.deleted_at IS NULL
                LEFT JOIN LATERAL (
                  SELECT at,weight FROM (
                    SELECT x.measured_at at,x.weight_kg weight,1 priority FROM growth_records x
                      WHERE x.farm_id=g.farm_id AND x.cattle_id=g.cattle_id AND x.measured_at<g.measured_at
                    UNION ALL
                    SELECT i.entry_date::timestamp,i.initial_weight_kg,0 priority FROM cattle_intake_records i
                      WHERE i.farm_id=g.farm_id AND i.cattle_id=g.cattle_id AND i.entry_date::timestamp<=g.measured_at
                  ) previous ORDER BY at DESC,priority DESC LIMIT 1
                ) p ON true
                WHERE g.farm_id=? AND g.measured_at>=? AND g.measured_at<?
                """, r -> {
            BigDecimal gain = r.getBigDecimal("gain");
            if (gain != null) out.add(new Gain(r.getObject("measured_day", LocalDate.class), gain));
        }, farm, from, to);
        return out;
    }
}
