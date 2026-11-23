package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.shared.SkinSet;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The skin set of readings work (V200): its side photos (reading_side_photos) and its close-ups' pins (reading_close_ups). */
@Repository
@RequiredArgsConstructor
class ReadingSkinRepository {
    private final JdbcTemplate jdbc;

    /** A side photo: sent once taskId is set; objectKey temporary until then, permanent after. */
    record SidePhoto(UUID id, UUID cattleId, String angle, String objectKey, String mediaType, UUID takenBy, UUID taskId,
                     LocalDateTime takenAt, LocalDateTime replacedAt) { }

    void insertSidePhoto(UUID farm, UUID id, UUID cattle, String angle, String key, String mediaType, LocalDateTime at, UUID by,
            LocalDateTime expires) {
        jdbc.update("""
                INSERT INTO reading_side_photos(id,farm_id,cattle_id,angle,object_key,media_type,taken_at,taken_by,expires_at)
                VALUES (?,?,?,?,?,?,?,?,?)""", id, farm, cattle, angle, key, mediaType, at, by, expires);
    }

    Optional<SidePhoto> sidePhoto(UUID farm, UUID id) {
        return jdbc.query("SELECT * FROM reading_side_photos WHERE farm_id=? AND id=?", (r, n) -> new SidePhoto(
                r.getObject("id", UUID.class), r.getObject("cattle_id", UUID.class), r.getString("angle"), r.getString("object_key"),
                r.getString("media_type"), r.getObject("taken_by", UUID.class), r.getObject("work_task_id", UUID.class),
                r.getObject("taken_at", LocalDateTime.class), r.getObject("replaced_at", LocalDateTime.class)), farm, id)
                .stream().findFirst();
    }

    /** An unsent side photo taken off; false when it was sent meanwhile. */
    boolean deleteUnsent(UUID farm, UUID id) {
        return jdbc.update("DELETE FROM reading_side_photos WHERE farm_id=? AND id=? AND work_task_id IS NULL", farm, id) == 1;
    }

    /** The set taken before for this work (sent again after it was returned) is kept, replaced. */
    void replaceSet(UUID farm, UUID task, LocalDateTime at) {
        jdbc.update("UPDATE reading_side_photos SET replaced_at=? WHERE farm_id=? AND work_task_id=? AND replaced_at IS NULL", at, farm, task);
        jdbc.update("UPDATE reading_close_ups SET replaced_at=? WHERE farm_id=? AND work_task_id=? AND replaced_at IS NULL", at, farm, task);
    }

    /** A side photo sent with readings work: kept at its permanent key, no longer expiring. */
    void send(UUID farm, UUID id, UUID task, String permanentKey) {
        if (jdbc.update("""
                UPDATE reading_side_photos SET work_task_id=?, object_key=?, expires_at=NULL
                WHERE farm_id=? AND id=? AND work_task_id IS NULL""", task, permanentKey, farm, id) != 1)
            throw new IllegalStateException("Side photo was sent meanwhile");
    }

    void insertCloseUp(UUID farm, UUID diagnosis, UUID task, SkinSet.Pin pin) {
        jdbc.update("INSERT INTO reading_close_ups(diagnosis_id,farm_id,work_task_id,side,pin_x,pin_y) VALUES (?,?,?,?,?,?)",
                diagnosis, farm, task, pin.side(), pin.x(), pin.y());
    }

    /** The work's set as it stands: one photo a side. */
    List<SidePhoto> currentSides(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT * FROM reading_side_photos WHERE farm_id=? AND work_task_id=? AND replaced_at IS NULL
                ORDER BY array_position(ARRAY['LEFT','FRONT','RIGHT','REAR']::varchar[], angle::varchar)""", (r, n) -> new SidePhoto(
                r.getObject("id", UUID.class), r.getObject("cattle_id", UUID.class), r.getString("angle"), r.getString("object_key"),
                r.getString("media_type"), r.getObject("taken_by", UUID.class), r.getObject("work_task_id", UUID.class),
                r.getObject("taken_at", LocalDateTime.class), null), farm, task);
    }

    /** A cow's newest check in its record: accepted readings or the intake line it came in by, the newer of the two. */
    Optional<AcceptanceDtos.LastCheck> lastCheck(UUID farm, UUID cattle) {
        return jdbc.query("""
                SELECT * FROM (
                    SELECT 'READINGS' AS source, r.work_task_id AS id, r.measured_at AS at, r.temperature, r.weight_kg, r.healthy
                    FROM work_task_readings r
                    WHERE r.farm_id=? AND r.cattle_id=? AND r.state='ACCEPTED' AND r.measured_at IS NOT NULL
                    UNION ALL
                    SELECT 'INTAKE', l.id, l.recorded_at, l.temperature, l.weight_kg, l.healthy
                    FROM intake_order_lines l WHERE l.farm_id=? AND l.cattle_id=? AND l.recorded_at IS NOT NULL
                ) c ORDER BY c.at DESC LIMIT 1""", (r, n) -> {
            String source = r.getString("source");
            UUID id = r.getObject("id", UUID.class);
            return new AcceptanceDtos.LastCheck(source, r.getObject("at", LocalDateTime.class), r.getBigDecimal("temperature"),
                    r.getBigDecimal("weight_kg"), source.equals("READINGS") ? readingsShots(farm, id) : intakeShots(farm, id),
                    (Boolean) r.getObject("healthy"));
        }, farm, cattle, farm, cattle).stream().findFirst();
    }

    private List<AcceptanceDtos.Shot> readingsShots(UUID farm, UUID task) {
        var shots = new java.util.ArrayList<>(jdbc.query("""
                SELECT id, angle FROM reading_side_photos WHERE farm_id=? AND work_task_id=? AND replaced_at IS NULL
                ORDER BY array_position(ARRAY['LEFT','FRONT','RIGHT','REAR']::varchar[], angle::varchar)""",
                (r, n) -> new AcceptanceDtos.Shot("SIDE", r.getString("angle"), null, null,
                        "/reading-side-photos/" + r.getObject("id", UUID.class) + "/image"), farm, task));
        shots.addAll(jdbc.query("""
                SELECT * FROM (SELECT id, predicted_label, confidence, created_at FROM diagnosis_records
                    WHERE farm_id=? AND work_task_id=? AND review_state='ACCEPTED' ORDER BY created_at DESC, id DESC LIMIT 2) d
                ORDER BY created_at, id""",
                (r, n) -> new AcceptanceDtos.Shot("AI", null, r.getString("predicted_label"), r.getBigDecimal("confidence"),
                        "/diagnoses/" + r.getObject("id", UUID.class) + "/image"), farm, task));
        return shots;
    }

    private List<AcceptanceDtos.Shot> intakeShots(UUID farm, UUID line) {
        return jdbc.query("""
                SELECT id, kind, angle, predicted_label, confidence FROM intake_line_scans
                WHERE farm_id=? AND line_id=? AND (angle IS NOT NULL OR (kind='AI' AND framed))
                ORDER BY angle IS NULL, array_position(ARRAY['LEFT','FRONT','RIGHT','REAR']::varchar[], angle::varchar), taken_at""",
                (r, n) -> {
                    boolean side = r.getString("angle") != null;
                    return new AcceptanceDtos.Shot(side ? "SIDE" : "AI", r.getString("angle"), side ? null : r.getString("predicted_label"),
                            side ? null : r.getBigDecimal("confidence"), "/intake-scans/" + r.getObject("id", UUID.class) + "/image");
                }, farm, line);
    }

    /** Where each close-up of the work was pinned, by its scan, sets replaced included. */
    Map<UUID, SkinSet.Pin> pins(UUID farm, UUID task) {
        var out = new LinkedHashMap<UUID, SkinSet.Pin>();
        jdbc.query("SELECT diagnosis_id, side, pin_x, pin_y FROM reading_close_ups WHERE farm_id=? AND work_task_id=?",
                r -> { out.put(r.getObject(1, UUID.class), new SkinSet.Pin(r.getString(2), r.getBigDecimal(3), r.getBigDecimal(4))); },
                farm, task);
        return out;
    }

    /** Side photos never sent whose time is up: their rows go, their temporary files are given back to be deleted. */
    List<String> expire(LocalDateTime now, int limit) {
        return jdbc.queryForList("""
                DELETE FROM reading_side_photos WHERE id IN (
                    SELECT id FROM reading_side_photos WHERE work_task_id IS NULL AND expires_at < ?
                    ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED)
                RETURNING object_key""", String.class, now, limit);
    }
}
