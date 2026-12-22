package com.smartcattle.core_service.domain.sales.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Batched read access to case treatments and work-given doses (medication_doses) for medication withdrawal safety checks. */
@Repository
@RequiredArgsConstructor
public class SaleWithdrawalRepository {
    private final NamedParameterJdbcTemplate jdbc;

    /** Same pending/submitted pair as the review queue. An urgent hold has no drug expiry date. */
    public List<UUID> pendingUrgentReviews(UUID farm, Collection<UUID> cattleIds) {
        if (cattleIds.isEmpty()) return List.of();
        return jdbc.queryForList("""
                SELECT DISTINCT r.cattle_id
                FROM work_task_readings r
                JOIN work_task_specs s ON s.farm_id = r.farm_id AND s.work_task_id = r.work_task_id
                JOIN work_tasks t ON t.farm_id = r.farm_id AND t.id = r.work_task_id
                WHERE r.farm_id = :farm AND r.cattle_id IN (:ids)
                  AND r.urgency = 'URGENT' AND r.state = 'PENDING'
                  AND s.review_state = 'SUBMITTED' AND t.status <> 'CANCELLED'
                """, Map.of("farm", farm, "ids", cattleIds), UUID.class);
    }

    public record TreatmentEvidence(
            UUID treatmentId,
            UUID cattleId,
            LocalDateTime startedAt,
            LocalDateTime endedAt,
            boolean hasMedication,
            Integer withdrawalDays,
            String medicationName) { }

    public List<TreatmentEvidence> activeTreatments(UUID farm, Collection<UUID> cattleIds) {
        var ids = cattleIds == null ? List.<UUID>of()
                : cattleIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT * FROM (
                    SELECT t.id, t.cattle_id, t.started_at, t.ended_at,
                           (t.medication_id IS NOT NULL) AS has_medication,
                           t.withdrawal_period_days AS withdrawal_days,
                           COALESCE(t.medication_name, m.name, t.condition_description) AS medication_name
                    FROM treatment_records t
                    LEFT JOIN medications m ON m.farm_id = t.farm_id AND m.id = t.medication_id
                    WHERE t.farm_id = :farm
                      AND t.cattle_id IN (:ids)
                      AND t.record_status = 'ACTIVE'
                    UNION ALL
                    -- A drug given by a lot's vaccine or deworming (or a one-off / catch-up shot): over when given; a dose
                    -- always means a drug, so an unknown withdrawal blocks.
                    SELECT d.id, d.cattle_id, d.given_at, d.given_at, TRUE, d.withdrawal_period_days, d.medication_name
                    FROM medication_doses d
                    WHERE d.farm_id = :farm
                      AND d.cattle_id IN (:ids)
                ) given
                ORDER BY cattle_id, started_at, id
                """,
                Map.of("farm", farm, "ids", ids),
                (row, index) -> new TreatmentEvidence(
                        row.getObject("id", UUID.class),
                        row.getObject("cattle_id", UUID.class),
                        row.getObject("started_at", LocalDateTime.class),
                        row.getObject("ended_at", LocalDateTime.class),
                        row.getBoolean("has_medication"),
                        row.getObject("withdrawal_days", Integer.class),
                        row.getString("medication_name")));
    }
}
