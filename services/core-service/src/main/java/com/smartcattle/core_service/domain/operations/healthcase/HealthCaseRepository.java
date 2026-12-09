package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseDetail;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseSummary;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.Entry;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class HealthCaseRepository {
    private final JdbcTemplate jdbc;

    /** The open case of a cow, as the service changes it. */
    record Open(UUID id, String status, String severity, long version) {}

    // A case can borrow an ordinary vacant barn. Once the cow returns to regular lot housing, it is no longer isolated.
    private static final String ISOLATED = "COALESCE(b.purpose = 'ISOLATION' OR (b.id = hc.separated_to AND own_barn.barn_id IS NULL), false)";

    private static final String SUMMARY = """
            SELECT hc.*, c.code AS cattle_code, b.name AS barn_name, %s AS isolated,
                pb.name AS lot_name, COALESCE(last.observed_at, held.measured_at) AS last_at,
                COALESCE(last.temperature, held.temperature) AS last_temperature,
                pl.template_name AS plan_name, pl.start_date AS plan_start, pl.length_days AS plan_length, pl.assess_day,
                hb.id AS home_barn_id, hb.name AS home_barn_name, ret.id AS return_task_id, ret.status AS return_status,
                ret.scheduled_at AS return_at, ret.assignee AS return_assignee, ret.review_state AS return_review,
                cul.id AS cull_task_id, cul.status AS cull_status, cul.scheduled_at AS cull_at, cul.assignee AS cull_assignee,
                cul.review_state AS cull_review, c.status = 'EXITED' AS exited,
                COALESCE(last.symptoms, held.seen) AS last_symptoms,
                (SELECT count(*) FROM health_records h WHERE h.case_id = hc.id AND h.record_status = 'ACTIVE') AS reports,
                (SELECT count(*) FROM treatment_records t WHERE t.case_id = hc.id AND t.record_status = 'ACTIVE') AS treatments,
                -- Readings showing a sign of illness it opened or joined that the owner has not decided yet: the latest,
                -- and whether any of them the worker held (answered on the readings, not on the case).
                held.task_id IS NOT NULL AS awaiting, held.task_id AS awaiting_task_id,
                EXISTS (SELECT 1 FROM work_task_readings w WHERE w.farm_id = hc.farm_id AND w.case_id = hc.id
                        AND w.state = 'PENDING' AND w.choice = 'HOLD') AS awaiting_held
            FROM health_cases hc
            JOIN cattle c ON c.farm_id = hc.farm_id AND c.id = hc.cattle_id
            LEFT JOIN barns b ON b.farm_id = c.farm_id AND b.id = c.barn_id
            LEFT JOIN lot_barns own_barn ON own_barn.farm_id=c.farm_id AND own_barn.barn_id=c.barn_id
                AND own_barn.production_batch_id=c.production_batch_id
            LEFT JOIN production_batches pb ON pb.farm_id = c.farm_id AND pb.id = c.production_batch_id
            LEFT JOIN cattle_treatment_plans pl ON pl.case_id = hc.id AND pl.ended_at IS NULL
            -- Home: the lot's barn the cow was last taken from, else the lot's first barn.
            LEFT JOIN barns hb ON hb.farm_id = pb.farm_id AND hb.id = COALESCE((SELECT m.from_barn_id FROM cattle_movement_records m
                JOIN lot_barns lb ON lb.farm_id = m.farm_id AND lb.barn_id = m.from_barn_id AND lb.production_batch_id = pb.id
                WHERE m.farm_id = c.farm_id AND m.cattle_id = c.id ORDER BY m.moved_at DESC, m.created_at DESC LIMIT 1), pb.barn_id)
            LEFT JOIN LATERAL (SELECT t.id, t.status, t.scheduled_at, s.review_state,
                    COALESCE(NULLIF(m.farm_display_name, ''), NULLIF(u.display_name, ''), u.username) AS assignee
                FROM work_task_specs s JOIN work_tasks t ON t.farm_id = s.farm_id AND t.id = s.work_task_id
                LEFT JOIN farm_memberships m ON m.id = t.assigned_membership_id LEFT JOIN users u ON u.id = m.user_id
                WHERE s.case_id = hc.id AND s.task_type = 'move' AND s.to_barn_id IS NOT NULL AND t.status <> 'CANCELLED'
                ORDER BY t.created_at DESC LIMIT 1) ret ON true
            LEFT JOIN LATERAL (SELECT t.id, t.status, t.scheduled_at, s.review_state,
                    COALESCE(NULLIF(m.farm_display_name, ''), NULLIF(u.display_name, ''), u.username) AS assignee
                FROM work_task_specs s JOIN work_tasks t ON t.farm_id = s.farm_id AND t.id = s.work_task_id
                LEFT JOIN farm_memberships m ON m.id = t.assigned_membership_id LEFT JOIN users u ON u.id = m.user_id
                WHERE s.case_id = hc.id AND s.task_type = 'cull' AND t.status <> 'CANCELLED'
                ORDER BY t.created_at DESC LIMIT 1) cul ON true
            LEFT JOIN LATERAL (SELECT h.observed_at, h.temperature, h.symptoms FROM health_records h
                WHERE h.case_id = hc.id AND h.record_status = 'ACTIVE' ORDER BY h.observed_at DESC LIMIT 1) last ON true
            -- Before anything is in the record, what the readings waiting saw (design: dấu hiệu bệnh vào sổ chờ duyệt).
            LEFT JOIN LATERAL (SELECT w.work_task_id AS task_id, w.measured_at, w.temperature,
                    (SELECT e.note FROM health_case_events e WHERE e.farm_id = hc.farm_id AND e.case_id = hc.id
                        AND e.kind = 'READINGS' ORDER BY e.at DESC LIMIT 1) AS seen
                FROM work_task_readings w WHERE w.farm_id = hc.farm_id AND w.case_id = hc.id AND w.state = 'PENDING'
                ORDER BY w.measured_at DESC LIMIT 1) held ON true
            """.formatted(ISOLATED);

    private static final RowMapper<CaseSummary> SUMMARY_ROW = (r, n) -> new CaseSummary(r.getObject("id", UUID.class),
            r.getObject("cattle_id", UUID.class), r.getString("cattle_code"), r.getString("barn_name"), r.getBoolean("isolated"),
            r.getString("lot_name"), r.getString("status"), r.getString("outcome"), r.getString("severity"),
            r.getString("source"), r.getString("diagnosis"), r.getObject("opened_at", LocalDateTime.class),
            r.getObject("decide_by", LocalDateTime.class), r.getObject("last_at", LocalDateTime.class),
            r.getBigDecimal("last_temperature"), r.getString("last_symptoms"), r.getInt("reports"), r.getInt("treatments"),
            r.getObject("withdrawal_until", LocalDate.class), r.getInt("relapse_count"),
            r.getObject("closed_at", LocalDateTime.class), r.getString("close_note"), r.getLong("version"),
            r.getBoolean("contagious"), r.getBoolean("separated_in_place"), r.getString("plan_name"),
            r.getObject("plan_start", LocalDate.class), (Integer) r.getObject("plan_length"), (Integer) r.getObject("assess_day"),
            r.getObject("home_barn_id", UUID.class), r.getString("home_barn_name"), r.getObject("return_task_id", UUID.class),
            r.getString("return_status"), r.getObject("return_at", LocalDateTime.class), r.getString("return_assignee"),
            r.getString("return_review"), r.getObject("cull_task_id", UUID.class), r.getString("cull_status"),
            r.getObject("cull_at", LocalDateTime.class), r.getString("cull_assignee"), r.getString("cull_review"),
            r.getBoolean("exited"), r.getBoolean("awaiting"), r.getObject("awaiting_task_id", UUID.class),
            r.getBoolean("awaiting_held"));

    /** Open cases of cows still on the farm: waiting for a decision first (soonest due), then by status. */
    List<CaseSummary> open(UUID farm) {
        return jdbc.query(SUMMARY + """
                WHERE hc.farm_id = ? AND hc.status <> 'CLOSED' AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
                ORDER BY CASE hc.status WHEN 'SUSPECTED' THEN 0 WHEN 'REVIEW' THEN 1 WHEN 'TREATING' THEN 2 ELSE 3 END,
                    hc.decide_by NULLS LAST, hc.opened_at DESC
                """, SUMMARY_ROW, farm);
    }

    /** Each cow's open case, and the closed ones still keeping a cow from sale. */
    List<HealthCaseDtos.CowState> states(UUID farm, LocalDate today) {
        return jdbc.query("""
                SELECT hc.cattle_id, hc.id, hc.status, hc.severity, hc.contagious, hc.separated_in_place, hc.withdrawal_until,
                    %s AS isolated, hb.name AS home_barn_name, hc.outcome
                FROM health_cases hc
                JOIN cattle c ON c.farm_id = hc.farm_id AND c.id = hc.cattle_id AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
                LEFT JOIN barns b ON b.farm_id = c.farm_id AND b.id = c.barn_id
                LEFT JOIN lot_barns own_barn ON own_barn.farm_id=c.farm_id AND own_barn.barn_id=c.barn_id
                    AND own_barn.production_batch_id=c.production_batch_id
                LEFT JOIN production_batches pb ON pb.farm_id = c.farm_id AND pb.id = c.production_batch_id
                -- Home: the lot's barn the cow was last taken from, else the lot's first barn.
            LEFT JOIN barns hb ON hb.farm_id = pb.farm_id AND hb.id = COALESCE((SELECT m.from_barn_id FROM cattle_movement_records m
                JOIN lot_barns lb ON lb.farm_id = m.farm_id AND lb.barn_id = m.from_barn_id AND lb.production_batch_id = pb.id
                WHERE m.farm_id = c.farm_id AND m.cattle_id = c.id ORDER BY m.moved_at DESC, m.created_at DESC LIMIT 1), pb.barn_id)
                WHERE hc.farm_id = ? AND (hc.status <> 'CLOSED' OR hc.withdrawal_until >= ?
                    -- Recovered, not sick, or closed before the book, but still in isolation until walked back:
                    -- its latest case only.
                    OR (%s AND (hc.outcome IN ('RECOVERED', 'NOT_SICK') OR hc.outcome IS NULL)
                        AND hc.closed_at = (SELECT max(x.closed_at) FROM health_cases x WHERE x.farm_id = hc.farm_id AND x.cattle_id = hc.cattle_id)
                        AND NOT EXISTS (SELECT 1 FROM health_cases o WHERE o.farm_id = hc.farm_id AND o.cattle_id = hc.cattle_id AND o.status <> 'CLOSED')))
                -- A cow's open case first, then its latest closed one: the field app shows the first.
                ORDER BY hc.cattle_id, hc.status = 'CLOSED', hc.closed_at DESC NULLS LAST
                """.formatted(ISOLATED, ISOLATED), (r, n) -> new HealthCaseDtos.CowState(r.getObject("cattle_id", UUID.class), r.getObject("id", UUID.class),
                r.getString("status"), r.getString("severity"), r.getBoolean("contagious"), r.getBoolean("isolated"),
                r.getBoolean("separated_in_place"), r.getObject("withdrawal_until", LocalDate.class), r.getString("home_barn_name"),
                r.getString("outcome")),
                farm, today);
    }

    /** A barn a cow may be walked back to: its name, whether it is for isolation, whether it takes animals. */
    record Barn(String name, boolean isolation, boolean active) {}

    Optional<Barn> barn(UUID farm, UUID id) {
        return jdbc.query("SELECT name, COALESCE(purpose = 'ISOLATION', false), status = 'ACTIVE' FROM barns WHERE farm_id = ? AND id = ?",
                (r, n) -> new Barn(r.getString(1), r.getBoolean(2), r.getBoolean(3)), farm, id).stream().findFirst();
    }

    /** Where a cow stood before it was moved into the barn it is in now, and the active worker who moved it. */
    record Pulled(UUID fromBarnId, UUID membershipId) {}

    Optional<Pulled> pulled(UUID farm, UUID cattle) {
        return jdbc.query("""
                SELECT m.from_barn_id, fm.id AS membership_id
                FROM cattle c
                JOIN cattle_movement_records m ON m.farm_id = c.farm_id AND m.cattle_id = c.id AND m.to_barn_id = c.barn_id
                LEFT JOIN farm_memberships fm ON fm.farm_id = m.farm_id AND fm.user_id = m.created_by
                    AND fm.farm_role = 'FIELD_WORKER' AND fm.status = 'ACTIVE'
                WHERE c.farm_id = ? AND c.id = ?
                ORDER BY m.moved_at DESC, m.created_at DESC LIMIT 1
                """, (r, n) -> new Pulled(r.getObject("from_barn_id", UUID.class), r.getObject("membership_id", UUID.class)),
                farm, cattle).stream().findFirst();
    }

    /** The primary keeper that day of the lot the cow belongs to (the other keeper when there is no primary). */
    Optional<UUID> cowKeeper(UUID farm, UUID cattle, java.time.LocalDate date) {
        return jdbc.query("""
                SELECT k.membership_id FROM cattle c
                JOIN lot_keepers k ON k.farm_id = c.farm_id AND k.production_batch_id = c.production_batch_id
                JOIN farm_memberships fm ON fm.farm_id = k.farm_id AND fm.id = k.membership_id AND fm.status = 'ACTIVE'
                WHERE c.farm_id = ? AND c.id = ? AND k.from_date <= ? AND (k.to_date IS NULL OR k.to_date >= ?)
                ORDER BY CASE k.role WHEN 'PRIMARY' THEN 0 ELSE 1 END, k.created_at LIMIT 1
                """, (r, n) -> r.getObject(1, UUID.class), farm, cattle, date, date).stream().findFirst();
    }

    /** The return task's case, cow and barn, when the task walks a recovered cow back. */
    record Return(UUID caseId, UUID cattleId, UUID barnId, String barnName, String caseStatus) {}

    record Cull(UUID caseId, UUID cattleId, String outcome, String closeNote) {}

    /** The case a culling task carries out. */
    Optional<Cull> cullOf(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT s.case_id, hc.cattle_id, hc.outcome, hc.close_note FROM work_task_specs s
                JOIN health_cases hc ON hc.farm_id = s.farm_id AND hc.id = s.case_id
                WHERE s.farm_id = ? AND s.work_task_id = ? AND s.task_type = 'cull'
                """, (r, n) -> new Cull(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3), r.getString(4)),
                farm, task).stream().findFirst();
    }

    Optional<Return> returnOf(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT s.case_id, hc.cattle_id, s.to_barn_id, b.name, hc.status FROM work_task_specs s
                JOIN health_cases hc ON hc.farm_id = s.farm_id AND hc.id = s.case_id
                JOIN barns b ON b.farm_id = s.farm_id AND b.id = s.to_barn_id
                WHERE s.farm_id = ? AND s.work_task_id = ? AND s.task_type = 'move'
                """, (r, n) -> new Return(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, UUID.class),
                r.getString(4), r.getString(5)), farm, task).stream().findFirst();
    }

    /** What a report's signs said: the picked codes, the triage level, and how the cow was separated. */
    void triaged(UUID farm, UUID record, List<String> signs, String level, String separated) {
        jdbc.update("UPDATE health_records SET signs = ?, triage = ?, separated = ? WHERE farm_id = ? AND id = ?",
                signs == null ? null : signs.toArray(String[]::new), level, separated, farm, record);
    }

    /** A contagious sign or a separation where the cow stands marks the case; neither is ever cleared by a later report. */
    /** The barn a cow was taken into when it was separated (the latest move counts). */
    void separatedTo(UUID farm, UUID id, UUID barn) {
        jdbc.update("UPDATE health_cases SET separated_to = ?, updated_at = now() WHERE farm_id = ? AND id = ?", barn, farm, id);
    }

    void mark(UUID farm, UUID id, boolean contagious, boolean inPlace) {
        jdbc.update("""
                UPDATE health_cases SET contagious = contagious OR ?, separated_in_place = separated_in_place OR ?, updated_at = now()
                WHERE farm_id = ? AND id = ?
                """, contagious, inPlace, farm, id);
    }

    /** The latest closed cases. */
    List<CaseSummary> closed(UUID farm, int limit) {
        return jdbc.query(SUMMARY + " WHERE hc.farm_id = ? AND hc.status = 'CLOSED' ORDER BY hc.closed_at DESC, hc.id LIMIT ?",
                SUMMARY_ROW, farm, limit);
    }

    Optional<CaseSummary> summary(UUID farm, UUID id) {
        return jdbc.query(SUMMARY + " WHERE hc.farm_id = ? AND hc.id = ?", SUMMARY_ROW, farm, id).stream().findFirst();
    }

    /** Reports, treatments and events of a case, oldest first, with who did each. */
    /**
     * The case as the owner reads it: its summary, its log, and its "Cập nhật thông số" whole (newest first): those that
     * put it in the book or joined it, and those taken of the cow while it was open; not the refused ones.
     */
    Optional<CaseDetail> detail(UUID farm, UUID id) {
        return summary(farm, id).map(s -> new CaseDetail(s, log(farm, id), readings(farm, id)));
    }

    List<UUID> readings(UUID farm, UUID id) {
        return jdbc.query("""
                SELECT r.work_task_id FROM work_task_readings r JOIN health_cases hc ON hc.farm_id = r.farm_id AND hc.id = ?
                JOIN work_tasks t ON t.farm_id = r.farm_id AND t.id = r.work_task_id
                WHERE r.farm_id = ? AND r.state <> 'REJECTED'
                  AND (r.case_id = hc.id OR (r.cattle_id = hc.cattle_id AND r.measured_at >= hc.opened_at
                       AND (hc.closed_at IS NULL OR r.measured_at <= hc.closed_at)))
                ORDER BY r.measured_at DESC, t.created_at DESC
                """, (r, n) -> r.getObject(1, UUID.class), id, farm);
    }

    List<Entry> log(UUID farm, UUID id) {
        return jdbc.query("""
                SELECT e.*, COALESCE(NULLIF(m.farm_display_name, ''), NULLIF(u.display_name, ''), u.username) AS by_name
                FROM (
                    SELECT h.observed_at AS at, 'REPORT' AS kind, h.symptoms AS title,
                        concat_ws(' · ', NULLIF(h.follow_up, ''), NULLIF(h.note, '')) AS detail, h.temperature, h.severity,
                        h.created_by AS actor, h.id AS record_id,
                        (SELECT count(*) FROM health_record_photo_links l WHERE l.farm_id = h.farm_id AND l.health_record_id = h.id) AS photos
                    FROM health_records h WHERE h.farm_id = ? AND h.case_id = ? AND h.record_status = 'ACTIVE'
                    UNION ALL
                    SELECT t.started_at, 'TREATMENT', COALESCE(t.medication_name, t.condition_description),
                        concat_ws(' · ', t.dosage, NULLIF(t.result, '')), NULL, NULL, t.created_by, NULL, 0
                    FROM treatment_records t WHERE t.farm_id = ? AND t.case_id = ? AND t.record_status = 'ACTIVE'
                    UNION ALL
                    SELECT ev.at, ev.kind, NULL, ev.note, NULL, NULL, ev.actor_id, NULL, 0
                    FROM health_case_events ev WHERE ev.farm_id = ? AND ev.case_id = ?
                ) e
                LEFT JOIN farm_memberships m ON m.farm_id = ? AND m.user_id = e.actor
                LEFT JOIN users u ON u.id = e.actor
                ORDER BY e.at, CASE WHEN e.kind IN ('OPENED', 'REOPENED') THEN 0 ELSE 1 END
                """, (r, n) -> new Entry(r.getObject("at", LocalDateTime.class), r.getString("kind"), r.getString("title"),
                        r.getString("detail"), r.getBigDecimal("temperature"), r.getString("severity"), r.getString("by_name"),
                        r.getObject("record_id", UUID.class), r.getInt("photos")),
                farm, id, farm, id, farm, id, farm);
    }

    /** A case as it is compared with others, with what is shown of it. */
    record Compared(CaseSimilarity.Features features, UUID cattleId, String cattleCode, String status, String outcome,
            String diagnosis) {}

    /** The farm's latest cases with all their reported symptoms and highest temperature, for comparing. */
    List<Compared> compared(UUID farm, int limit) {
        return jdbc.query("""
                SELECT hc.id, hc.cattle_id, hc.status, hc.outcome, hc.diagnosis, hc.opened_at, c.code, c.barn_id, b.purpose,
                    string_agg(h.symptoms, ' · ' ORDER BY h.observed_at) AS symptoms, max(h.temperature) AS temperature
                FROM health_cases hc
                JOIN cattle c ON c.farm_id = hc.farm_id AND c.id = hc.cattle_id
                LEFT JOIN barns b ON b.farm_id = c.farm_id AND b.id = c.barn_id
                LEFT JOIN health_records h ON h.case_id = hc.id AND h.record_status = 'ACTIVE'
                WHERE hc.farm_id = ?
                GROUP BY hc.id, c.code, c.barn_id, b.purpose
                ORDER BY hc.opened_at DESC LIMIT ?
                """, (r, n) -> new Compared(CaseSimilarity.Features.of(r.getObject("id", UUID.class),
                        r.getObject("opened_at", LocalDateTime.class), r.getObject("barn_id", UUID.class), r.getString("purpose"),
                        r.getString("symptoms"), r.getBigDecimal("temperature")), r.getObject("cattle_id", UUID.class),
                        r.getString("code"), r.getString("status"), r.getString("outcome"), r.getString("diagnosis")),
                farm, limit);
    }

    Optional<Open> openOf(UUID farm, UUID cattle) {
        return jdbc.query("SELECT id, status, severity, version FROM health_cases WHERE farm_id = ? AND cattle_id = ? AND status <> 'CLOSED'",
                OPEN_ROW, farm, cattle).stream().findFirst();
    }

    Optional<Open> lock(UUID farm, UUID id) {
        return jdbc.query("SELECT id, status, severity, version FROM health_cases WHERE farm_id = ? AND id = ? FOR UPDATE",
                OPEN_ROW, farm, id).stream().findFirst();
    }

    private static final RowMapper<Open> OPEN_ROW = (r, n) -> new Open(r.getObject("id", UUID.class), r.getString("status"),
            r.getString("severity"), r.getLong("version"));

    /** A case of this cow closed as recovered since then: bad again, it is reopened as a relapse. */
    Optional<UUID> recoveredSince(UUID farm, UUID cattle, LocalDateTime since) {
        return jdbc.query("""
                SELECT id FROM health_cases WHERE farm_id = ? AND cattle_id = ? AND outcome = 'RECOVERED' AND closed_at >= ?
                ORDER BY closed_at DESC LIMIT 1
                """, (r, n) -> r.getObject(1, UUID.class), farm, cattle, since).stream().findFirst();
    }

    UUID insert(UUID farm, UUID cattle, String status, String severity, String source, UUID actor, LocalDateTime at,
            LocalDateTime decideBy) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO health_cases(id, farm_id, cattle_id, status, severity, source, opened_by, opened_at, decide_by)
                VALUES (?,?,?,?,?,?,?,?,?)
                """, id, farm, cattle, status, severity, source, actor, at, decideBy);
        return id;
    }

    void reopen(UUID farm, UUID id, String severity, LocalDateTime decideBy) {
        jdbc.update("""
                UPDATE health_cases SET status = 'SUSPECTED', outcome = NULL, severity = ?, decide_by = ?, closed_by = NULL,
                    closed_at = NULL, close_note = NULL, relapse_count = relapse_count + 1, version = version + 1, updated_at = now()
                WHERE farm_id = ? AND id = ?
                """, severity, decideBy, farm, id);
    }

    /** Another report on an open case: it keeps the worst severity seen. */
    void worse(UUID farm, UUID id, String severity) {
        jdbc.update("UPDATE health_cases SET severity = ?, version = version + 1, updated_at = now() WHERE farm_id = ? AND id = ?",
                severity, farm, id);
    }

    void move(UUID farm, UUID id, String status, String diagnosis) {
        jdbc.update("""
                UPDATE health_cases SET status = ?, diagnosis = COALESCE(?, diagnosis), decide_by = NULL, version = version + 1,
                    updated_at = now()
                WHERE farm_id = ? AND id = ?
                """, status, diagnosis, farm, id);
    }

    void close(UUID farm, UUID id, String outcome, String note, String diagnosis, UUID actor, LocalDateTime at) {
        jdbc.update("""
                UPDATE health_cases SET status = 'CLOSED', outcome = ?, close_note = ?, diagnosis = COALESCE(?, diagnosis),
                    decide_by = NULL, closed_by = ?, closed_at = ?, version = version + 1, updated_at = now()
                WHERE farm_id = ? AND id = ?
                """, outcome, note, diagnosis, actor, at, farm, id);
    }

    /** A drug given in the case keeps the cow from sale until its withdrawal ends; the latest end wins. */
    void withdrawalUntil(UUID farm, UUID id, LocalDate until) {
        jdbc.update("""
                UPDATE health_cases SET withdrawal_until = GREATEST(COALESCE(withdrawal_until, ?), ?), updated_at = now()
                WHERE farm_id = ? AND id = ?
                """, until, until, farm, id);
    }

    void attachHealthRecord(UUID farm, UUID record, UUID caseId) {
        jdbc.update("UPDATE health_records SET case_id = ? WHERE farm_id = ? AND id = ?", caseId, farm, record);
    }

    void attachTreatment(UUID farm, UUID record, UUID caseId) {
        jdbc.update("UPDATE treatment_records SET case_id = ? WHERE farm_id = ? AND id = ?", caseId, farm, record);
    }

    void event(UUID farm, UUID caseId, String kind, UUID actor, LocalDateTime at, String note) {
        jdbc.update("INSERT INTO health_case_events(id, farm_id, case_id, kind, actor_id, at, note) VALUES (?,?,?,?,?,?,?)",
                UUID.randomUUID(), farm, caseId, kind, actor, at, note);
    }
}
