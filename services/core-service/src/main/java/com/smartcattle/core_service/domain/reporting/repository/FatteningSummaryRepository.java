package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.domain.operations.fcr.FcrPolicy;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.FcrBasis;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.FcrSection;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.MissingWeight;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.OpenFeedTask;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.FeedingSection;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.FinancialSection;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.HealthSection;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.HerdScope;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.Summary;
import com.smartcattle.core_service.domain.reporting.dto.ScopedFinancialDtos;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class FatteningSummaryRepository {
    private static final String DENOMINATOR_RULE = "BATCH_MEMBERSHIPS_OVERLAPPING_WINDOW";
    private static final String HEALTH_POLICY_VERSION = "experimental-v1";
    private static final String HEALTH_LIMITATION = "EXPERIMENTAL_HEALTH_INDEX_NOT_CLINICAL";

    private final JdbcTemplate jdbc;

    public Summary buildSummary(
            UUID farm,
            UUID batchId,
            LocalDateTime from,
            LocalDateTime to,
            LocalDate financialFrom,
            LocalDate financialTo,
            FcrPolicy.Result fcrResult,
            ScopedFinancialDtos.Report financialReport) {
        BatchHeader batch = jdbc.query(
                        "SELECT name, status FROM production_batches WHERE farm_id = ? AND id = ?",
                        (rs, row) -> new BatchHeader(rs.getString("name"), rs.getString("status")),
                        farm, batchId)
                .stream()
                .findFirst()
                .orElseThrow(OperationsNotFoundException::new);

        Timestamp start = Timestamp.valueOf(from);
        Timestamp end = Timestamp.valueOf(to);

        HerdScope herd = queryHerdScope(farm, batchId, start, end);
        FeedingSection feeding = queryFeeding(farm, batchId, start, end);
        HealthSection health = queryHealth(farm, batchId, start, end);

        List<String> fcrReasons = fcrResult.reasons().stream().map(Enum::name).toList();
        FcrSection fcrSection = new FcrSection(
                fcrResult.fcr(), fcrResult.totalFeedKg(), fcrResult.totalGainKg(), fcrReasons);

        FinancialSection financialSection = new FinancialSection(
                financialReport.currency(),
                financialFrom,
                financialTo,
                financialReport.revenue(),
                financialReport.directExpenses(),
                financialReport.attributedCattleExpenses(),
                financialReport.identifiedExpenses(),
                financialReport.periodDifference(),
                financialReport.farmContext().unresolvedCattleExpenses().size(),
                financialReport.farmContext().unresolvedSales().size(),
                financialReport.interpretation(),
                financialReport.allocationPolicy());

        return new Summary(
                farm,
                batchId,
                batch.name(),
                batch.status(),
                from,
                to,
                herd,
                fcrSection,
                feeding,
                health,
                financialSection,
                basis(fcrResult));
    }

    private static FcrBasis basis(FcrPolicy.Result result) {
        var b = result.boundaries();
        var missing = b.stream()
                .<MissingWeight>mapMulti((w, out) -> {
                    if (w.fromKg() == null) out.accept(new MissingWeight(w.cattleId(), "FROM"));
                    if (w.toKg() == null) out.accept(new MissingWeight(w.cattleId(), "TO"));
                })
                .toList();
        var openTasks = result.openFeedTasks().stream()
                .map(t -> new OpenFeedTask(t.workTaskId(), t.scheduledAt(), t.assigneeName(), t.state()))
                .toList();
        return new FcrBasis(
                b.size(),
                b.stream().filter(FcrPolicy.WeightBoundary::joined).count(),
                b.stream().filter(w -> w.exit() == FcrPolicy.Exit.SOLD).count(),
                b.stream().filter(w -> w.exit() == FcrPolicy.Exit.EXITED).count(),
                b.stream().filter(w -> w.exit() == FcrPolicy.Exit.MOVED).count(),
                b.stream().filter(w -> w.exit() == FcrPolicy.Exit.EXITED && !w.weighedAtExit()).count(),
                missing,
                openTasks);
    }

    private HerdScope queryHerdScope(UUID farm, UUID batchId, Timestamp start, Timestamp end) {
        long currentActive = count(
                "SELECT count(*) FROM cattle WHERE farm_id = ? AND production_batch_id = ? AND status = 'ACTIVE' AND deleted_at IS NULL",
                farm, batchId);
        long windowMembers = count("""
                SELECT count(DISTINCT m.cattle_id)
                FROM cattle_batch_memberships m
                WHERE m.farm_id = ? AND m.production_batch_id = ?
                  AND m.effective_from < ? AND (m.effective_to IS NULL OR m.effective_to > ?)
                """, farm, batchId, end, start);
        long soldInWindow = count("""
                SELECT count(DISTINCT i.cattle_id)
                FROM cattle_sale_items i
                JOIN sale_transactions t ON t.farm_id = i.farm_id AND t.id = i.sale_transaction_id
                WHERE i.farm_id = ? AND t.sold_at >= ? AND t.sold_at < ?
                  AND EXISTS (
                    SELECT 1 FROM cattle_batch_memberships m
                    WHERE m.farm_id = i.farm_id AND m.cattle_id = i.cattle_id
                      AND m.production_batch_id = ?
                      AND m.effective_from <= t.sold_at
                      AND (m.effective_to IS NULL OR m.effective_to >= t.sold_at)
                  )
                """, farm, start, end, batchId);
        return new HerdScope(currentActive, windowMembers, soldInWindow, DENOMINATOR_RULE);
    }

    private FeedingSection queryFeeding(UUID farm, UUID batchId, Timestamp start, Timestamp end) {
        return jdbc.queryForObject("""
                SELECT count(*) AS active_log_count,
                       count(*) FILTER (WHERE quantity_kg IS NOT NULL) AS converted_log_count,
                       count(*) FILTER (WHERE quantity_kg IS NULL) AS unconverted_log_count,
                       coalesce(sum(quantity_kg), 0) AS known_quantity_kg,
                       coalesce(sum(cost_amount), 0) AS recorded_feed_cost
                FROM daily_feed_logs
                WHERE farm_id = ? AND production_batch_id = ? AND status = 'ACTIVE'
                  AND fed_at >= ? AND fed_at < ?
                """, (rs, row) -> new FeedingSection(
                rs.getLong("active_log_count"),
                rs.getLong("converted_log_count"),
                rs.getLong("unconverted_log_count"),
                rs.getBigDecimal("known_quantity_kg"),
                rs.getBigDecimal("recorded_feed_cost")),
                farm, batchId, start, end);
    }

    private HealthSection queryHealth(UUID farm, UUID batchId, Timestamp start, Timestamp end) {
        ObservationCounts obs = jdbc.queryForObject("""
                SELECT count(*) AS observation_count,
                       count(*) FILTER (WHERE h.severity = 'SEVERE') AS severe_count
                FROM health_records h
                WHERE h.farm_id = ? AND h.record_status = 'ACTIVE'
                  AND h.observed_at >= ? AND h.observed_at < ?
                  AND EXISTS (
                    SELECT 1
                    FROM cattle_batch_memberships m
                    WHERE m.farm_id = h.farm_id
                      AND m.cattle_id = h.cattle_id
                      AND m.production_batch_id = ?
                      AND m.effective_from <= h.observed_at
                      AND (m.effective_to IS NULL OR m.effective_to > h.observed_at)
                  )
                """, (rs, row) -> new ObservationCounts(rs.getLong("observation_count"), rs.getLong("severe_count")),
                farm, start, end, batchId);

        TreatmentCounts tx = jdbc.queryForObject("""
                SELECT count(*) AS treatment_count,
                       coalesce(sum(t.cost_amount), 0) AS recorded_treatment_cost,
                       count(*) FILTER (WHERE t.cost_amount IS NULL) AS unknown_price_count
                FROM treatment_records t
                WHERE t.farm_id = ? AND t.record_status = 'ACTIVE'
                  AND t.started_at >= ? AND t.started_at < ?
                  AND EXISTS (
                    SELECT 1
                    FROM cattle_batch_memberships m
                    WHERE m.farm_id = t.farm_id
                      AND m.cattle_id = t.cattle_id
                      AND m.production_batch_id = ?
                      AND m.effective_from <= t.started_at
                      AND (m.effective_to IS NULL OR m.effective_to > t.started_at)
                  )
                """, (rs, row) -> new TreatmentCounts(
                rs.getLong("treatment_count"),
                rs.getBigDecimal("recorded_treatment_cost"),
                rs.getLong("unknown_price_count")),
                farm, start, end, batchId);

        return new HealthSection(
                obs.observationCount(),
                obs.severeCount(),
                tx.treatmentCount(),
                tx.recordedTreatmentCost(),
                tx.unknownPriceCount(),
                true,
                HEALTH_POLICY_VERSION,
                HEALTH_LIMITATION);
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    private record BatchHeader(String name, String status) { }
    private record ObservationCounts(long observationCount, long severeCount) { }
    private record TreatmentCounts(long treatmentCount, BigDecimal recordedTreatmentCost, long unknownPriceCount) { }
}
