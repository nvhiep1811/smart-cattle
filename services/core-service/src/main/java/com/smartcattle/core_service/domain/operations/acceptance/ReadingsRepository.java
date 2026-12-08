package com.smartcattle.core_service.domain.operations.acceptance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The readings a "Cập nhật thông số" work holds until the owner decides (work_task_readings). */
@Repository
@RequiredArgsConstructor
class ReadingsRepository {
    private static final TypeReference<List<String>> CODES = new TypeReference<>() {};
    private static final TypeReference<List<ReadingsTriage.Signal>> SIGNALS = new TypeReference<>() {};
    private final JdbcTemplate jdbc;
    private final ObjectMapper json = new ObjectMapper();

    /** healthy: TRUE Khoẻ, FALSE showing signs, NULL not assessed (V196). */
    record Row(UUID cattleId, BigDecimal temperature, BigDecimal weightKg, Boolean healthy, List<String> signs,
               List<String> otherSigns, String note, LocalDateTime measuredAt, String state, String urgency, List<ReadingsTriage.Signal> signals,
               String choice, String reason, UUID homeBarnId, UUID caseId) {
        boolean urgent() { return "URGENT".equals(urgency); }
    }

    /** A re-check: the work it settles, its cow, and what it found once accepted (SICK, HEALTHY). */
    record Recheck(UUID task, UUID origin, UUID cattleId, String outcome) {}

    /** Where a cow stands: its barn, and whether that barn is for isolation. */
    record Place(UUID barnId, boolean isolation) {}

    /** The cow's tag when it stands on the farm now. */
    Optional<String> activeCode(UUID farm, UUID cattle) {
        return jdbc.query("SELECT code FROM cattle WHERE farm_id=? AND id=? AND status='ACTIVE'", (r, n) -> r.getString(1), farm, cattle)
                .stream().findFirst();
    }

    /** Status of a non-deleted cow on the farm (empty when missing or belongs to another farm). */
    Optional<String> cattleStatus(UUID farm, UUID cattle) {
        return jdbc.query(
                "SELECT status FROM cattle WHERE farm_id = ? AND id = ? AND deleted_at IS NULL",
                (r, n) -> r.getString(1), farm, cattle).stream().findFirst();
    }

    /** New readings for the work, or the ones it is sent again with: held again, a full check (V197). */
    void put(UUID farm, UUID task, UUID cattle, BigDecimal temperature, BigDecimal weightKg, Boolean healthy,
             List<String> signs, List<String> otherSigns, List<ReadingsTriage.Signal> signals, String note, LocalDateTime at) {
        jdbc.update("""
                INSERT INTO work_task_readings(work_task_id,farm_id,cattle_id,temperature,weight_kg,healthy,signs,other_signs,signals,
                    note,measured_at)
                VALUES (?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,?)
                ON CONFLICT (work_task_id) DO UPDATE SET cattle_id=EXCLUDED.cattle_id, temperature=EXCLUDED.temperature,
                    weight_kg=EXCLUDED.weight_kg, healthy=EXCLUDED.healthy, signs=EXCLUDED.signs, other_signs=EXCLUDED.other_signs,
                    signals=EXCLUDED.signals, note=EXCLUDED.note, measured_at=EXCLUDED.measured_at,
                    state='PENDING', updated_at=now()
                """, task, farm, cattle, temperature, weightKg, healthy, write(signs), write(otherSigns), writeSignals(signals),
                note, at);
    }

    Optional<Row> find(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT cattle_id,temperature,weight_kg,signs::text,other_signs::text,note,measured_at,state,
                       urgency,signals::text,choice,worker_reason,home_barn_id,case_id,healthy
                FROM work_task_readings WHERE farm_id=? AND work_task_id=?
                """, (r, n) -> new Row(r.getObject(1, UUID.class), r.getBigDecimal(2), r.getBigDecimal(3),
                r.getObject(15, Boolean.class), read(r.getString(4)), read(r.getString(5)), r.getString(6),
                r.getObject(7, LocalDateTime.class), r.getString(8), r.getString(9), signals(r.getString(10)), r.getString(11),
                r.getString(12), r.getObject(13, UUID.class), r.getObject(14, UUID.class)), farm, task)
                .stream().findFirst();
    }

    /** What the server made of the readings, and the worker's choice for urgent ones. */
    void triaged(UUID farm, UUID task, boolean urgent, List<ReadingsTriage.Signal> signals, String choice, String reason,
                 UUID homeBarn) {
        jdbc.update("""
                UPDATE work_task_readings SET urgency=?, signals=?::jsonb, choice=?, worker_reason=?, home_barn_id=?, case_id=NULL,
                    updated_at=now()
                WHERE farm_id=? AND work_task_id=?
                """, urgent ? "URGENT" : "NORMAL", writeSignals(signals), choice, reason, homeBarn, farm, task);
    }

    /** The case urgent readings sent at once opened. */
    /** Readings handed in and waiting for the owner, on a case: the work and the worker's choice (SEND, HOLD, none). */
    record Waiting(UUID task, String choice) {}

    List<Waiting> waitingOn(UUID farm, UUID caseId) {
        return jdbc.query("""
                SELECT r.work_task_id, r.choice FROM work_task_readings r
                JOIN work_task_specs s ON s.farm_id = r.farm_id AND s.work_task_id = r.work_task_id
                WHERE r.farm_id = ? AND r.case_id = ? AND r.state = 'PENDING' AND s.review_state = 'SUBMITTED'
                ORDER BY r.measured_at
                """, (rs, n) -> new Waiting(rs.getObject(1, UUID.class), rs.getString(2)), farm, caseId);
    }

    void caseOf(UUID farm, UUID task, UUID caseId) {
        jdbc.update("UPDATE work_task_readings SET case_id=?, updated_at=now() WHERE farm_id=? AND work_task_id=?", caseId, farm, task);
    }

    /** The cow's barn now, and whether it is an isolation barn. */
    Optional<Place> place(UUID farm, UUID cattle) {
        return jdbc.query("""
                SELECT c.barn_id, b.purpose='ISOLATION' FROM cattle c LEFT JOIN barns b ON b.farm_id=c.farm_id AND b.id=c.barn_id
                WHERE c.farm_id=? AND c.id=?
                """, (r, n) -> new Place(r.getObject(1, UUID.class), r.getBoolean(2)), farm, cattle).stream().findFirst();
    }

    /** Where the case opened by urgent readings took the cow: into a barn, or apart where it stood. */
    Optional<AcceptanceDtos.Separated> separated(UUID farm, UUID caseId) {
        return jdbc.query("""
                SELECT CASE WHEN hc.separated_to IS NOT NULL THEN 'MOVED' WHEN hc.separated_in_place THEN 'IN_PLACE' END AS mode, b.name
                FROM health_cases hc LEFT JOIN barns b ON b.farm_id = hc.farm_id AND b.id = hc.separated_to
                WHERE hc.farm_id = ? AND hc.id = ?
                """, (r, n) -> new AcceptanceDtos.Separated(r.getString(1), r.getString(2)), farm, caseId)
                .stream().filter(sep -> sep.mode() != null).findFirst();
    }

    /** An isolation barn in use with room for one more, the first by name. */
    Optional<UUID> isolationBarn(UUID farm) {
        return jdbc.query("""
                SELECT b.id FROM barns b
                WHERE b.farm_id=? AND b.purpose='ISOLATION' AND b.status='ACTIVE'
                  AND (b.capacity IS NULL OR (SELECT count(*) FROM cattle c WHERE c.farm_id=b.farm_id AND c.barn_id=b.id
                       AND c.status='ACTIVE' AND c.deleted_at IS NULL) < b.capacity)
                ORDER BY b.name LIMIT 1
                """, (r, n) -> r.getObject(1, UUID.class), farm).stream().findFirst();
    }

    void recheck(UUID farm, UUID task, UUID origin, UUID cattle) {
        jdbc.update("INSERT INTO reading_rechecks(work_task_id,farm_id,origin_task_id,cattle_id) VALUES (?,?,?,?)",
                task, farm, origin, cattle);
    }

    Optional<Recheck> recheckOf(UUID farm, UUID task) {
        return jdbc.query("SELECT work_task_id,origin_task_id,cattle_id,outcome FROM reading_rechecks WHERE farm_id=? AND work_task_id=?",
                (r, n) -> new Recheck(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, UUID.class), r.getString(4)),
                farm, task).stream().findFirst();
    }

    Optional<Recheck> recheckFor(UUID farm, UUID origin) {
        return jdbc.query("SELECT work_task_id,origin_task_id,cattle_id,outcome FROM reading_rechecks WHERE farm_id=? AND origin_task_id=?",
                (r, n) -> new Recheck(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, UUID.class), r.getString(4)),
                farm, origin).stream().findFirst();
    }

    /** What the accepted re-check found; settled once. */
    boolean settle(UUID farm, UUID task, String outcome) {
        return jdbc.update("UPDATE reading_rechecks SET outcome=? WHERE farm_id=? AND work_task_id=? AND outcome IS NULL",
                outcome, farm, task) > 0;
    }

    /**
     * Who measures a cow again: the keepers of its lot today other than the worker being checked, then the farm's owners.
     * Active memberships only, the longest-standing keeper first.
     */
    List<UUID> recheckers(UUID farm, UUID cattle, UUID worker, java.time.LocalDate today) {
        List<UUID> keepers = jdbc.query("""
                SELECT k.membership_id FROM lot_keepers k
                JOIN cattle c ON c.farm_id=k.farm_id AND c.production_batch_id=k.production_batch_id
                JOIN farm_memberships m ON m.farm_id=k.farm_id AND m.id=k.membership_id AND m.status='ACTIVE'
                WHERE k.farm_id=? AND c.id=? AND k.membership_id<>? AND k.from_date<=? AND (k.to_date IS NULL OR k.to_date>=?)
                GROUP BY k.membership_id ORDER BY min(k.from_date)
                """, (r, n) -> r.getObject(1, UUID.class), farm, cattle, worker, today, today);
        List<UUID> owners = jdbc.query("""
                SELECT id FROM farm_memberships WHERE farm_id=? AND farm_role='FARM_OWNER' AND status='ACTIVE' ORDER BY created_at
                """, (r, n) -> r.getObject(1, UUID.class), farm);
        return concat(keepers, owners);
    }

    private static List<UUID> concat(List<UUID> first, List<UUID> then) {
        var all = new java.util.ArrayList<>(first);
        then.stream().filter(id -> !all.contains(id)).forEach(all::add);
        return all;
    }

    /** The owner's decision on held readings; decided ones are left alone. */
    boolean decide(UUID farm, UUID task, String state) {
        return jdbc.update("UPDATE work_task_readings SET state=?, updated_at=now() WHERE farm_id=? AND work_task_id=? AND state='PENDING'",
                state, farm, task) > 0;
    }

    /** The cow's weight before the readings: its last weigh-in then, else its intake weight. */
    BigDecimal weightBefore(UUID farm, UUID cattle, LocalDateTime at) {
        return jdbc.query("""
                SELECT COALESCE((SELECT g.weight_kg FROM growth_records g WHERE g.farm_id=? AND g.cattle_id=? AND g.measured_at<?
                                 ORDER BY g.measured_at DESC LIMIT 1),
                                (SELECT i.initial_weight_kg FROM cattle_intake_records i WHERE i.farm_id=? AND i.cattle_id=?
                                 ORDER BY i.created_at DESC LIMIT 1))
                """, (r, n) -> r.getBigDecimal(1), farm, cattle, at, farm, cattle).getFirst();
    }

    private String writeSignals(List<ReadingsTriage.Signal> signals) {
        try { return json.writeValueAsString(signals == null ? List.of() : signals); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot encode signals", e); }
    }

    private List<ReadingsTriage.Signal> signals(String text) {
        try { return text == null ? List.of() : json.readValue(text, SIGNALS); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot read signals", e); }
    }

    private String write(List<String> codes) {
        try { return json.writeValueAsString(codes == null ? List.of() : codes); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot encode signs", e); }
    }

    private List<String> read(String text) {
        try { return text == null ? List.of() : json.readValue(text, CODES); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot read signs", e); }
    }
}
