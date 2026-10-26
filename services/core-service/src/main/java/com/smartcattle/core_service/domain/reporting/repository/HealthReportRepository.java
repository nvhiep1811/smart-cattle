package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import com.smartcattle.core_service.domain.reporting.dto.HealthReportDtos.Observation;
import com.smartcattle.core_service.domain.reporting.dto.HealthReportDtos.Report;
import com.smartcattle.core_service.domain.reporting.dto.HealthReportDtos.SeverityCount;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class HealthReportRepository {
    private final JdbcTemplate jdbc;

    public Report snapshot(UUID farm, LocalDate from, LocalDate to, int page, int size) {
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.atStartOfDay();
        HealthTotals totals = jdbc.queryForObject("""
                SELECT count(*) AS total_count,
                       count(*) FILTER (WHERE severity = 'MILD') AS mild_count,
                       count(*) FILTER (WHERE severity = 'MODERATE') AS moderate_count,
                       count(*) FILTER (WHERE severity = 'SEVERE') AS severe_count
                FROM health_records
                WHERE farm_id = ? AND record_status='ACTIVE' AND observed_at >= ? AND observed_at < ?
                """, (result, row) -> new HealthTotals(result.getLong("total_count"),
                result.getLong("mild_count"), result.getLong("moderate_count"),
                result.getLong("severe_count")), farm, Timestamp.valueOf(start), Timestamp.valueOf(end));

        long treatmentCount = countEvents("treatment_records", "started_at", farm, start, end);
        long vaccinationCount = countEvents("vaccination_records", "vaccinated_at", farm, start, end);
        List<Observation> observations = jdbc.query("""
                SELECT id, cattle_id, observed_at, symptoms, temperature, severity, follow_up, note
                FROM health_records
                WHERE farm_id = ? AND record_status='ACTIVE' AND observed_at >= ? AND observed_at < ?
                ORDER BY observed_at DESC, id DESC
                LIMIT ? OFFSET ?
                """, (result, row) -> observation(result), farm, Timestamp.valueOf(start),
                Timestamp.valueOf(end), size, (long) page * size);

        return new Report(farm, from, to, totals.totalCount(), severityCounts(totals), treatmentCount,
                vaccinationCount, PageResponse.of(observations, page, size, totals.totalCount()));
    }

    private long countEvents(String table, String timestampColumn, UUID farm, LocalDateTime start,
                             LocalDateTime end) {
        String sql = "SELECT count(*) FROM " + table + " WHERE farm_id = ? AND record_status='ACTIVE' AND " + timestampColumn
                + " >= ? AND " + timestampColumn + " < ?";
        Long count = jdbc.queryForObject(sql, Long.class, farm, Timestamp.valueOf(start), Timestamp.valueOf(end));
        return count == null ? 0 : count;
    }

    private List<SeverityCount> severityCounts(HealthTotals totals) {
        return List.of(new SeverityCount(Severity.MILD, totals.mildCount()),
                new SeverityCount(Severity.MODERATE, totals.moderateCount()),
                new SeverityCount(Severity.SEVERE, totals.severeCount()));
    }

    private Observation observation(ResultSet result) throws SQLException {
        return new Observation(result.getObject("id", UUID.class), result.getObject("cattle_id", UUID.class),
                result.getTimestamp("observed_at").toLocalDateTime(), result.getString("symptoms"),
                result.getBigDecimal("temperature"), Severity.valueOf(result.getString("severity")),
                result.getString("follow_up"), result.getString("note"));
    }

    private record HealthTotals(long totalCount, long mildCount, long moderateCount, long severeCount) { }
}
