package com.smartcattle.core_service.domain.operations.vaccination;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Shots given by Tiêm phòng / Tiêm bù work the owner accepted (one dose row per cow, named by the task's vaccine), beside
 * the vaccination records written directly. The caller has already checked the farm.
 */
@Repository
@RequiredArgsConstructor
public class VaccinationsGivenRepository {
    private final JdbcTemplate jdbc;

    /** One shot: the dose row's id, the cow, the vaccine and when it was given. */
    public record TaskShot(UUID doseId, UUID cattleId, String vaccineName, LocalDateTime givenAt, UUID workTaskId) { }

    /** Newest first; one cow when {@code cattle} is given, else the farm. */
    public List<TaskShot> taskShots(UUID farm, UUID cattle, int limit) {
        return jdbc.query("""
                SELECT d.id,d.cattle_id,d.medication_name,d.given_at,d.work_task_id FROM medication_doses d
                JOIN work_task_specs s ON s.farm_id=d.farm_id AND s.work_task_id=d.work_task_id
                JOIN cattle c ON c.farm_id=d.farm_id AND c.id=d.cattle_id AND c.deleted_at IS NULL
                WHERE d.farm_id=? AND (?::uuid IS NULL OR d.cattle_id=?::uuid)
                  AND d.source IN ('VACCINE','CATCH_UP') AND s.review_state='ACCEPTED'
                ORDER BY d.given_at DESC LIMIT ?
                """, (r, n) -> new TaskShot(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3),
                r.getObject(4, LocalDateTime.class), r.getObject(5, UUID.class)), farm, cattle, cattle, limit);
    }

    public long countTaskShots(UUID farm, UUID cattle) {
        Long n = jdbc.queryForObject("""
                SELECT count(*) FROM medication_doses d
                JOIN work_task_specs s ON s.farm_id=d.farm_id AND s.work_task_id=d.work_task_id
                JOIN cattle c ON c.farm_id=d.farm_id AND c.id=d.cattle_id AND c.deleted_at IS NULL
                WHERE d.farm_id=? AND (?::uuid IS NULL OR d.cattle_id=?::uuid)
                  AND d.source IN ('VACCINE','CATCH_UP') AND s.review_state='ACCEPTED'
                """, Long.class, farm, cattle, cattle);
        return n == null ? 0 : n;
    }
}
