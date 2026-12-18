package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.reporting.api.ScopedHerdCounts.Group;
import com.smartcattle.core_service.domain.reporting.dto.HerdReportDtos.GroupCount;
import com.smartcattle.core_service.domain.reporting.dto.HerdReportDtos.Report;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class HerdReportRepository {
    private static final int MAX_GROUPS = 1_000;
    private static final int GROUP_QUERY_LIMIT = MAX_GROUPS + 1;

    private final JdbcTemplate jdbc;

    /** Resolve active catalog entries before counting: an empty group has no row in the normal snapshot. */
    public List<Group> matchingActiveGroups(UUID farm, String normalizedName) {
        return jdbc.query("""
                WITH active_groups AS (
                    SELECT farm_id, id, name, true AS barn FROM barns WHERE farm_id = ? AND status = 'ACTIVE'
                    UNION ALL
                    SELECT farm_id, id, name, false FROM production_batches WHERE farm_id = ? AND status = 'ACTIVE'
                ), candidates AS (
                    SELECT * FROM active_groups
                    WHERE position((' ' || ? || ' ') in
                          (' ' || regexp_replace(fold_vi(normalize(name, NFC)), '[^[:alnum:]]+', ' ', 'g') || ' ')) > 0
                    LIMIT 51
                )
                SELECT g.barn, g.id, g.name, count(c.id) AS cattle_count
                FROM candidates g LEFT JOIN cattle c
                  ON c.farm_id = g.farm_id AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
                 AND ((g.barn AND c.barn_id = g.id) OR (NOT g.barn AND c.production_batch_id = g.id))
                GROUP BY g.barn, g.id, g.name
                """, (row, number) -> new Group(row.getBoolean("barn"), row.getObject("id", UUID.class),
                row.getString("name"), row.getLong("cattle_count")), farm, farm, normalizedName);
    }

    public Report snapshot(UUID farm) {
        LifecycleSnapshot lifecycle = jdbc.queryForObject("""
                SELECT transaction_timestamp() AS generated_at,
                       count(*) AS total_count,
                       count(*) FILTER (WHERE status = 'ACTIVE') AS active_count,
                       count(*) FILTER (WHERE status = 'SOLD') AS sold_count,
                       count(*) FILTER (WHERE status = 'EXITED') AS exited_count
                FROM cattle
                WHERE farm_id = ? AND deleted_at IS NULL
                """, (result, row) -> new LifecycleSnapshot(
                result.getTimestamp("generated_at").toInstant(),
                result.getLong("total_count"),
                result.getLong("active_count"),
                result.getLong("sold_count"),
                result.getLong("exited_count")), farm);

        List<GroupCount> byBarn = groupsByBarn(farm);
        List<GroupCount> byProductionBatch = groupsByProductionBatch(farm);
        requireWithinLimit(byBarn, "barn");
        requireWithinLimit(byProductionBatch, "production batch");

        return new Report(farm, lifecycle.generatedAt(), lifecycle.totalCount(), lifecycle.activeCount(),
                lifecycle.soldCount(), lifecycle.exitedCount(), List.copyOf(byBarn),
                List.copyOf(byProductionBatch));
    }

    private List<GroupCount> groupsByBarn(UUID farm) {
        return jdbc.query("""
                SELECT c.barn_id AS id, b.name, count(*) AS cattle_count
                FROM cattle c
                LEFT JOIN barns b ON b.farm_id = c.farm_id AND b.id = c.barn_id
                WHERE c.farm_id = ? AND c.deleted_at IS NULL AND c.status = 'ACTIVE'
                  AND (c.barn_id IS NULL OR b.id IS NOT NULL)
                GROUP BY c.barn_id, b.name
                ORDER BY c.barn_id NULLS FIRST, b.name, c.barn_id
                LIMIT %d
                """.formatted(GROUP_QUERY_LIMIT), (result, row) -> groupCount(result), farm);
    }

    private List<GroupCount> groupsByProductionBatch(UUID farm) {
        return jdbc.query("""
                SELECT c.production_batch_id AS id, p.name, count(*) AS cattle_count
                FROM cattle c
                LEFT JOIN production_batches p ON p.farm_id = c.farm_id AND p.id = c.production_batch_id
                WHERE c.farm_id = ? AND c.deleted_at IS NULL AND c.status = 'ACTIVE'
                  AND (c.production_batch_id IS NULL OR p.id IS NOT NULL)
                GROUP BY c.production_batch_id, p.name
                ORDER BY c.production_batch_id NULLS FIRST, p.name, c.production_batch_id
                LIMIT %d
                """.formatted(GROUP_QUERY_LIMIT), (result, row) -> groupCount(result), farm);
    }

    private GroupCount groupCount(ResultSet result) throws SQLException {
        UUID id = result.getObject("id", UUID.class);
        return new GroupCount(id, result.getString("name"), id == null, result.getLong("cattle_count"));
    }

    private void requireWithinLimit(List<GroupCount> groups, String dimension) {
        if (groups.size() > MAX_GROUPS) {
            throw new AppException(ErrorCode.INVALID_INPUT,
                    "Herd report exceeds the maximum of " + MAX_GROUPS + " " + dimension + " groups");
        }
    }

    private record LifecycleSnapshot(Instant generatedAt, long totalCount, long activeCount,
                                     long soldCount, long exitedCount) { }
}
