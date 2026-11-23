package com.smartcattle.core_service.domain.sales.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Caller owns the farm transaction/lock; UUID order is supplied in Java's canonical lock order. */
@Repository
@RequiredArgsConstructor
public class SaleChronologyRepository {
    private final JdbcTemplate jdbc;

    public record ChronologySnapshot(String code, String status, LocalDate entryDate, boolean terminal,
                                     List<LocalDateTime> currentStarts, LocalDateTime latestEvent) { }
    private record CattleRow(UUID id, String code, String status, LocalDate entryDate) { }
    private record EventRow(UUID cattleId, LocalDateTime at) { }

    public Map<UUID, ChronologySnapshot> lockSnapshots(UUID farm, List<UUID> orderedIds) {
        var sql = new NamedParameterJdbcTemplate(jdbc);
        var parameters = Map.of("farm", farm, "ids", orderedIds);
        var cattle = sql.query("""
                SELECT c.id,c.code,c.status,i.entry_date FROM cattle c
                JOIN cattle_intake_records i ON i.farm_id=c.farm_id AND i.cattle_id=c.id
                WHERE c.farm_id=:farm AND c.id IN (:ids) AND c.deleted_at IS NULL
                ORDER BY array_position(ARRAY[:ids]::uuid[],c.id) FOR UPDATE OF c
                """, parameters, (row, index) -> new CattleRow(row.getObject(1, UUID.class), row.getString(2),
                row.getString(3), row.getObject(4, LocalDate.class)));
        var terminal = new HashSet<>(sql.query("""
                SELECT cattle_id FROM cattle_sale_items WHERE farm_id=:farm AND cattle_id IN (:ids)
                UNION SELECT cattle_id FROM cattle_exit_records WHERE farm_id=:farm AND cattle_id IN (:ids)
                """, parameters, (row, index) -> row.getObject(1, UUID.class)));
        Map<UUID, List<LocalDateTime>> starts = new HashMap<>();
        for (var start : sql.query("""
                SELECT cattle_id,effective_from FROM cattle_batch_memberships
                WHERE farm_id=:farm AND cattle_id IN (:ids) AND effective_to IS NULL
                ORDER BY array_position(ARRAY[:ids]::uuid[],cattle_id) FOR UPDATE
                """, parameters, (row, index) -> new EventRow(row.getObject(1, UUID.class), row.getObject(2, LocalDateTime.class)))) {
            starts.computeIfAbsent(start.cattleId(), ignored -> new ArrayList<>()).add(start.at());
        }
        Map<UUID, LocalDateTime> latest = new HashMap<>();
        for (var event : sql.query("""
                SELECT cattle_id,max(event_at) FROM (
                  SELECT cattle_id,measured_at event_at FROM growth_records WHERE farm_id=:farm AND cattle_id IN (:ids)
                  UNION ALL SELECT cattle_id,moved_at FROM cattle_movement_records WHERE farm_id=:farm AND cattle_id IN (:ids)
                  UNION ALL SELECT cattle_id,observed_at FROM health_records WHERE farm_id=:farm AND cattle_id IN (:ids) AND record_status='ACTIVE'
                  UNION ALL SELECT cattle_id,performed_at FROM care_records WHERE farm_id=:farm AND cattle_id IN (:ids) AND record_status='ACTIVE'
                  UNION ALL SELECT cattle_id,vaccinated_at FROM vaccination_records WHERE farm_id=:farm AND cattle_id IN (:ids) AND record_status='ACTIVE'
                  UNION ALL SELECT cattle_id,greatest(started_at,ended_at) FROM treatment_records WHERE farm_id=:farm AND cattle_id IN (:ids) AND record_status='ACTIVE'
                ) events GROUP BY cattle_id
                """, parameters, (row, index) -> new EventRow(row.getObject(1, UUID.class), row.getObject(2, LocalDateTime.class)))) {
            if (event.at() != null) latest.put(event.cattleId(), event.at());
        }
        Map<UUID, ChronologySnapshot> snapshots = new HashMap<>();
        for (var row : cattle) {
            snapshots.put(row.id(), new ChronologySnapshot(row.code(), row.status(), row.entryDate(),
                    terminal.contains(row.id()), List.copyOf(starts.getOrDefault(row.id(), List.of())), latest.get(row.id())));
        }
        return Map.copyOf(snapshots);
    }

    /** The membership a terminal event closed; {@code lot} is null for a cow that was in no lot. */
    public record ClosedMembership(UUID lot) { }

    /** Closes the cow's one open lot membership; null when none was open at that time. */
    public ClosedMembership closeCurrentMembership(UUID farm, UUID cattle, LocalDateTime at) {
        List<ClosedMembership> closed = jdbc.query("""
                UPDATE cattle_batch_memberships SET effective_to=?
                WHERE farm_id=? AND cattle_id=? AND effective_to IS NULL AND effective_from<=?
                RETURNING production_batch_id
                """, (row, n) -> new ClosedMembership(row.getObject(1, UUID.class)), at, farm, cattle, at);
        return closed.size() == 1 ? closed.getFirst() : null;
    }
}
