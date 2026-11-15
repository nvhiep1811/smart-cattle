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

/** Batched read access to active treatments for medication withdrawal safety checks. */
@Repository
@RequiredArgsConstructor
public class SaleWithdrawalRepository {
    private final NamedParameterJdbcTemplate jdbc;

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
                SELECT t.id, t.cattle_id, t.started_at, t.ended_at,
                       (t.medication_id IS NOT NULL) AS has_medication,
                       t.withdrawal_period_days AS withdrawal_days,
                       COALESCE(t.medication_name, m.name, t.condition_description) AS medication_name
                FROM treatment_records t
                LEFT JOIN medications m ON m.farm_id = t.farm_id AND m.id = t.medication_id
                WHERE t.farm_id = :farm
                  AND t.cattle_id IN (:ids)
                  AND t.record_status = 'ACTIVE'
                ORDER BY t.cattle_id, t.started_at, t.id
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
