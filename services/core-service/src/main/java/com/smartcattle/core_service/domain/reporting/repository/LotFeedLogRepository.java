package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.FeedLogItem;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.FeedTypeTotal;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.Meal;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.Source;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.WeighRound;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class LotFeedLogRepository {
    private static final double ROUND_SHARE = 0.8;

    private final JdbcTemplate jdbc;

    public LocalDate requireBatchStartDate(UUID farm, UUID batchId) {
        return jdbc.query(
                        "SELECT start_date FROM production_batches WHERE farm_id = ? AND id = ?",
                        (rs, row) -> rs.getObject("start_date", LocalDate.class),
                        farm, batchId)
                .stream()
                .findFirst()
                .orElseThrow(OperationsNotFoundException::new);
    }

    /**
     * The lot's feed logs fed in [from, to), newest first. {@code inFcrWindow} marks the rows inside [fcrFrom, fcrTo)
     * — the FCR period, which may end before {@code to} so later feedings show as not yet counted. Voided rows (a
     * repriced or cancelled log's predecessor) only when {@code includeVoided}.
     */
    public List<FeedLogItem> listFeedLogs(UUID farm, UUID batchId, LocalDateTime from, LocalDateTime to,
                                          LocalDateTime fcrFrom, LocalDateTime fcrTo, boolean includeVoided) {
        return jdbc.query("""
                SELECT l.id,
                       l.fed_at,
                       coalesce(wt.scheduled_at, l.occurrence_at) AS scheduled_at,
                       s.plan_slot,
                       l.feed_type_id,
                       ft.name AS feed_type_name,
                       l.quantity,
                       l.unit,
                       l.quantity_kg,
                       l.unit_price,
                       l.cost_amount,
                       l.work_task_id,
                       coalesce(u_fed.display_name, u_fed.username) AS fed_by_name,
                       coalesce(u_dec.display_name, u_dec.username) AS decided_by_name,
                       coalesce(u_cr.display_name, u_cr.username) AS created_by_name,
                       t.trough,
                       coalesce(ph.photo_count, 0) AS photo_count,
                       l.status,
                       l.void_reason,
                       l.predecessor_id,
                       l.replacement_reason,
                       s.plan_date,
                       coalesce(wt.planned_starts_at, wt.scheduled_at) AS planned_start,
                       s.handed_in_at AS received_at,
                       EXISTS (SELECT 1 FROM work_task_review_events ev
                               WHERE ev.farm_id = l.farm_id AND ev.work_task_id = l.work_task_id
                                 AND ev.event = 'AUTO_ACCEPT') AS auto_accepted
                FROM daily_feed_logs l
                JOIN feed_types ft ON ft.farm_id = l.farm_id AND ft.id = l.feed_type_id
                LEFT JOIN work_tasks wt ON wt.farm_id = l.farm_id AND wt.id = l.work_task_id
                LEFT JOIN work_task_specs s ON s.farm_id = l.farm_id AND s.work_task_id = l.work_task_id
                LEFT JOIN users u_fed ON u_fed.id = coalesce(l.fed_by, l.created_by)
                LEFT JOIN users u_dec ON u_dec.id = s.decided_by
                LEFT JOIN users u_cr ON u_cr.id = l.created_by
                LEFT JOIN LATERAL (
                    SELECT lt.trough
                    FROM lot_feed_troughs lt
                    WHERE lt.farm_id = l.farm_id AND lt.work_task_id = l.work_task_id
                    ORDER BY lt.created_at DESC
                    LIMIT 1
                ) t ON l.work_task_id IS NOT NULL
                LEFT JOIN LATERAL (
                    SELECT count(DISTINCT fl.attachment_id)::int AS photo_count
                    FROM work_task_evidence_files ef
                    JOIN work_task_evidence_file_links fl ON fl.evidence_file_id = ef.id
                    WHERE ef.farm_id = l.farm_id AND ef.work_task_id = l.work_task_id
                ) ph ON l.work_task_id IS NOT NULL
                WHERE l.farm_id = ?
                  AND l.production_batch_id = ?
                  AND l.fed_at >= ? AND l.fed_at < ?
                  AND (? OR l.status = 'ACTIVE')
                ORDER BY l.fed_at DESC, l.created_at DESC, l.id DESC
                """, (rs, n) -> {
            LocalDateTime fedAt = rs.getTimestamp("fed_at").toLocalDateTime();
            Timestamp schedTs = rs.getTimestamp("scheduled_at");
            LocalDateTime scheduledAt = schedTs == null ? null : schedTs.toLocalDateTime();
            UUID taskId = rs.getObject("work_task_id", UUID.class);
            String decidedBy = rs.getString("decided_by_name");
            String createdBy = rs.getString("created_by_name");
            boolean autoApproved = taskId != null && rs.getBoolean("auto_accepted");
            String approvedBy = taskId != null ? decidedBy : createdBy;
            boolean inWindow = !fedAt.isBefore(fcrFrom) && fedAt.isBefore(fcrTo);
            LocalDateTime mealAt = taskId == null ? null
                    : mealAt(rs.getObject("plan_date", LocalDate.class), rs.getString("plan_slot"),
                            rs.getObject("planned_start", LocalDateTime.class));
            LocalDateTime receivedAt = rs.getObject("received_at", LocalDateTime.class);
            return new FeedLogItem(
                    rs.getObject("id", UUID.class),
                    fedAt,
                    scheduledAt,
                    deriveMeal(rs.getString("plan_slot"), scheduledAt != null ? scheduledAt : fedAt),
                    rs.getObject("feed_type_id", UUID.class),
                    rs.getString("feed_type_name"),
                    rs.getBigDecimal("quantity"),
                    rs.getString("unit"),
                    rs.getBigDecimal("quantity_kg"),
                    rs.getBigDecimal("unit_price"),
                    rs.getBigDecimal("cost_amount"),
                    taskId,
                    rs.getString("fed_by_name"),
                    approvedBy,
                    autoApproved,
                    rs.getString("trough"),
                    rs.getInt("photo_count"),
                    taskId != null ? Source.TASK : Source.MANUAL,
                    rs.getString("status"),
                    rs.getString("void_reason"),
                    rs.getObject("predecessor_id", UUID.class),
                    rs.getString("replacement_reason"),
                    inWindow,
                    mealAt,
                    mealAt == null ? null : (int) java.time.Duration.between(mealAt, fedAt).toMinutes(),
                    receivedAt);
        }, farm, batchId, Timestamp.valueOf(from), Timestamp.valueOf(to), includeVoided);
    }

    /** A plan item's slot ("16:00|Cho ăn chiều") on its day, else the task's planned start. */
    static LocalDateTime mealAt(LocalDate planDate, String slot, LocalDateTime plannedStart) {
        if (planDate != null && slot != null && slot.length() >= 5) {
            try {
                return planDate.atTime(LocalTime.parse(slot.substring(0, 5)));
            } catch (java.time.format.DateTimeParseException ignored) {
                // A slot without a clock time: the planned start.
            }
        }
        return plannedStart;
    }

    public List<FeedTypeTotal> summarizeByFeedType(List<FeedLogItem> items) {
        Map<UUID, List<FeedLogItem>> activeByType = new LinkedHashMap<>();
        Map<UUID, List<BigDecimal>> allPricesByType = new HashMap<>();
        for (FeedLogItem item : items) {
            if (!"ACTIVE".equals(item.status())) continue;
            if (item.unitPrice() != null) {
                allPricesByType.computeIfAbsent(item.feedTypeId(), k -> new ArrayList<>()).add(item.unitPrice());
            }
            if (item.inFcrWindow()) {
                activeByType.computeIfAbsent(item.feedTypeId(), k -> new ArrayList<>()).add(item);
            } else {
                activeByType.computeIfAbsent(item.feedTypeId(), k -> new ArrayList<>());
            }
        }
        Map<UUID, FeedLogItem> sampleByType = new HashMap<>();
        for (FeedLogItem item : items) {
            if ("ACTIVE".equals(item.status())) sampleByType.putIfAbsent(item.feedTypeId(), item);
        }
        List<FeedTypeTotal> totals = new ArrayList<>();
        for (var entry : activeByType.entrySet()) {
            UUID feedTypeId = entry.getKey();
            FeedLogItem sample = sampleByType.get(feedTypeId);
            if (sample == null) continue;
            List<FeedLogItem> inWindow = entry.getValue();
            BigDecimal qty = BigDecimal.ZERO;
            BigDecimal kg = BigDecimal.ZERO;
            boolean hasKg = false;
            BigDecimal cost = BigDecimal.ZERO;
            for (FeedLogItem row : inWindow) {
                if (row.quantity() != null) qty = qty.add(row.quantity());
                if (row.quantityKg() != null) {
                    kg = kg.add(row.quantityKg());
                    hasKg = true;
                }
                if (row.costAmount() != null) cost = cost.add(row.costAmount());
            }
            totals.add(new FeedTypeTotal(
                    feedTypeId,
                    sample.feedTypeName(),
                    sample.unit(),
                    inWindow.size(),
                    qty,
                    hasKg ? kg : null,
                    cost,
                    median(allPricesByType.getOrDefault(feedTypeId, List.of()))));
        }
        return totals;
    }

    public List<WeighRound> weighRounds(UUID farm, UUID batchId) {
        requireBatchStartDate(farm, batchId);
        List<MemberSpan> spans = jdbc.query("""
                SELECT m.cattle_id,
                       m.effective_from::date AS from_day,
                       m.effective_to::date AS to_day,
                       i.entry_date,
                       i.initial_weight_kg,
                       st.sold_at::date AS sold_day,
                       x.exited_at::date AS exit_day
                FROM cattle_batch_memberships m
                JOIN cattle c ON c.farm_id = m.farm_id AND c.id = m.cattle_id AND c.deleted_at IS NULL
                LEFT JOIN cattle_intake_records i ON i.farm_id = m.farm_id AND i.cattle_id = m.cattle_id
                LEFT JOIN cattle_sale_items si ON si.farm_id = m.farm_id AND si.cattle_id = m.cattle_id
                LEFT JOIN sale_transactions st ON st.farm_id = si.farm_id AND st.id = si.sale_transaction_id
                LEFT JOIN cattle_exit_records x ON x.farm_id = m.farm_id AND x.cattle_id = m.cattle_id
                WHERE m.farm_id = ? AND m.production_batch_id = ?
                """, (rs, n) -> new MemberSpan(
                rs.getObject("cattle_id", UUID.class),
                rs.getObject("from_day", LocalDate.class),
                rs.getObject("to_day", LocalDate.class),
                rs.getObject("entry_date", LocalDate.class),
                rs.getBigDecimal("initial_weight_kg"),
                rs.getObject("sold_day", LocalDate.class),
                rs.getObject("exit_day", LocalDate.class)), farm, batchId);

        if (spans.isEmpty()) return List.of();

        Map<LocalDate, Set<UUID>> weighedByDay = new HashMap<>();
        Set<LocalDate> intakeDays = new HashSet<>();
        TreeSet<LocalDate> candidateDays = new TreeSet<>();

        for (MemberSpan s : spans) {
            if (s.entryDate() != null && s.initialWeightKg() != null && !s.entryDate().isBefore(s.fromDay())) {
                weighedByDay.computeIfAbsent(s.entryDate(), k -> new HashSet<>()).add(s.cattleId());
                intakeDays.add(s.entryDate());
                candidateDays.add(s.entryDate());
            }
        }

        jdbc.query("""
                SELECT DISTINCT g.cattle_id, g.measured_at::date AS day
                FROM growth_records g
                WHERE g.farm_id = ?
                  AND EXISTS (
                      SELECT 1 FROM cattle_batch_memberships m
                      WHERE m.farm_id = g.farm_id
                        AND m.production_batch_id = ?
                        AND m.cattle_id = g.cattle_id
                        AND g.measured_at::date >= m.effective_from::date
                        AND (m.effective_to IS NULL OR g.measured_at::date <= m.effective_to::date)
                  )
                """, (rs) -> {
            LocalDate day = rs.getObject("day", LocalDate.class);
            UUID cattleId = rs.getObject("cattle_id", UUID.class);
            if (day != null && cattleId != null) {
                weighedByDay.computeIfAbsent(day, k -> new HashSet<>()).add(cattleId);
                candidateDays.add(day);
            }
        }, farm, batchId);

        List<WeighRound> rounds = new ArrayList<>();
        for (LocalDate day : candidateDays) {
            Set<UUID> present = new HashSet<>();
            for (MemberSpan s : spans) {
                if (s.presentOn(day)) present.add(s.cattleId());
            }
            if (present.isEmpty()) continue;
            Set<UUID> weighed = weighedByDay.getOrDefault(day, Set.of());
            int weighedPresent = 0;
            for (UUID id : present) {
                if (weighed.contains(id)) weighedPresent++;
            }
            int threshold = (int) Math.ceil(present.size() * ROUND_SHARE);
            if (weighedPresent >= threshold) {
                rounds.add(new WeighRound(day, weighedPresent, present.size(), intakeDays.contains(day)));
            }
        }
        rounds.sort(Comparator.comparing(WeighRound::date).reversed());
        return rounds;
    }

    static Meal deriveMeal(String planSlot, LocalDateTime fallbackAt) {
        if (planSlot != null && !planSlot.isBlank()) {
            String lower = planSlot.toLowerCase(Locale.ROOT);
            if (lower.contains("sáng") || lower.contains("sang") || lower.contains("morning")) return Meal.MORNING;
            if (lower.contains("chiều") || lower.contains("chieu") || lower.contains("afternoon")) return Meal.AFTERNOON;
            int pipe = planSlot.indexOf('|');
            if (pipe > 0) {
                try {
                    LocalTime slotTime = LocalTime.parse(planSlot.substring(0, pipe).trim());
                    return mealFromHour(slotTime.getHour());
                } catch (RuntimeException ignored) {
                    // fall through to timestamp hour
                }
            }
        }
        return fallbackAt == null ? Meal.OTHER : mealFromHour(fallbackAt.getHour());
    }

    private static Meal mealFromHour(int hour) {
        if (hour >= 4 && hour < 12) return Meal.MORNING;
        if (hour >= 12 && hour < 19) return Meal.AFTERNOON;
        return Meal.OTHER;
    }

    static BigDecimal median(List<BigDecimal> values) {
        if (values.isEmpty()) return null;
        List<BigDecimal> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int mid = sorted.size() / 2;
        if (sorted.size() % 2 == 1) return sorted.get(mid);
        return sorted.get(mid - 1).add(sorted.get(mid)).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
    }

    private record MemberSpan(
            UUID cattleId,
            LocalDate fromDay,
            LocalDate toDay,
            LocalDate entryDate,
            BigDecimal initialWeightKg,
            LocalDate soldDay,
            LocalDate exitDay) {
        boolean presentOn(LocalDate day) {
            if (fromDay != null && day.isBefore(fromDay)) return false;
            if (toDay != null && day.isAfter(toDay)) return false;
            if (soldDay != null && soldDay.isBefore(day)) return false;
            if (exitDay != null && exitDay.isBefore(day)) return false;
            return true;
        }
    }
}
