package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos.FeedLogRow;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos.FeedTypeTotal;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos.Report;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class FeedingReportRepository {
    private static final int MAX_GROUPS = 1_000;
    private static final int GROUP_QUERY_LIMIT = MAX_GROUPS + 1;

    private final JdbcTemplate jdbc;

    public Report snapshot(UUID farm, LocalDate from, LocalDate to, int page, int size) {
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.atStartOfDay();
        FeedTotals totals = jdbc.queryForObject("""
                SELECT count(*) AS active_log_count, coalesce(sum(cost_amount), 0) AS total_cost
                FROM daily_feed_logs
                WHERE farm_id = ? AND status = 'ACTIVE' AND fed_at >= ? AND fed_at < ?
                """, (result, row) -> new FeedTotals(result.getLong("active_log_count"),
                result.getBigDecimal("total_cost")), farm, Timestamp.valueOf(start), Timestamp.valueOf(end));

        List<FeedTypeTotal> groups = groupedTotals(farm, start, end);
        if (groups.size() > MAX_GROUPS) {
            throw new AppException(ErrorCode.INVALID_INPUT,
                    "Feeding report exceeds the maximum of " + MAX_GROUPS + " feed type/unit groups");
        }

        List<FeedLogRow> rows = jdbc.query("""
                SELECT id, feed_type_id, unit, fed_at, quantity, quantity_kg, unit_price, cost_amount,
                       barn_id, production_batch_id, note
                FROM daily_feed_logs
                WHERE farm_id = ? AND status = 'ACTIVE' AND fed_at >= ? AND fed_at < ?
                ORDER BY fed_at DESC, id DESC
                LIMIT ? OFFSET ?
                """, (result, row) -> feedLog(result), farm, Timestamp.valueOf(start),
                Timestamp.valueOf(end), size, (long) page * size);

        return new Report(farm, from, to, totals.activeLogCount(), totals.totalCost(),
                List.copyOf(groups), PageResponse.of(rows, page, size, totals.activeLogCount()));
    }

    private List<FeedTypeTotal> groupedTotals(UUID farm, LocalDateTime start, LocalDateTime end) {
        return jdbc.query("""
                SELECT l.feed_type_id, f.name AS current_name, l.unit,
                       sum(l.quantity) AS total_quantity,
                       coalesce(sum(l.quantity_kg), 0) AS known_quantity_kg,
                       count(*) FILTER (WHERE l.quantity_kg IS NOT NULL) AS converted_log_count,
                       count(*) FILTER (WHERE l.quantity_kg IS NULL) AS unconverted_log_count,
                       sum(l.cost_amount) AS total_cost
                FROM daily_feed_logs l
                LEFT JOIN feed_types f ON f.farm_id = l.farm_id AND f.id = l.feed_type_id
                WHERE l.farm_id = ? AND l.status = 'ACTIVE' AND l.fed_at >= ? AND l.fed_at < ?
                  AND f.id IS NOT NULL
                GROUP BY l.feed_type_id, f.name, l.unit
                ORDER BY f.name, l.unit, l.feed_type_id
                LIMIT %d
                """.formatted(GROUP_QUERY_LIMIT), (result, row) -> feedTypeTotal(result),
                farm, Timestamp.valueOf(start), Timestamp.valueOf(end));
    }

    private FeedTypeTotal feedTypeTotal(ResultSet result) throws SQLException {
        return new FeedTypeTotal(result.getObject("feed_type_id", UUID.class), result.getString("current_name"),
                result.getString("unit"), result.getBigDecimal("total_quantity"),
                result.getBigDecimal("known_quantity_kg"), result.getLong("converted_log_count"),
                result.getLong("unconverted_log_count"), result.getBigDecimal("total_cost"));
    }

    private FeedLogRow feedLog(ResultSet result) throws SQLException {
        return new FeedLogRow(result.getObject("id", UUID.class), result.getObject("feed_type_id", UUID.class),
                result.getString("unit"), result.getTimestamp("fed_at").toLocalDateTime(),
                result.getBigDecimal("quantity"), result.getBigDecimal("quantity_kg"),
                result.getBigDecimal("unit_price"), result.getBigDecimal("cost_amount"),
                result.getObject("barn_id", UUID.class), result.getObject("production_batch_id", UUID.class),
                result.getString("note"));
    }

    private record FeedTotals(long activeLogCount, BigDecimal totalCost) { }
}
