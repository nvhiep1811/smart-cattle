package com.smartcattle.core_service.domain.reporting.repository;

import com.smartcattle.core_service.domain.reporting.dto.LotEconomicsDtos.PricePoint;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads a lot's cows with their intake, weighings, sale or exit and expenses (Mô phỏng lãi). */
@Repository
@RequiredArgsConstructor
public class LotEconomicsRepository {
    private final JdbcTemplate jdbc;

    public record Lot(String name, String status, LocalDate start, LocalDate expectedEnd) {}

    public Optional<Lot> lot(UUID farm, UUID lot) {
        return jdbc.query("SELECT name, status, start_date, expected_end_date FROM production_batches WHERE farm_id=? AND id=?",
                (r, n) -> new Lot(r.getString(1), r.getString(2), r.getObject(3, LocalDate.class), r.getObject(4, LocalDate.class)),
                farm, lot).stream().findFirst();
    }

    /** A cow of the lot: its time in it (from its lot history, else the lot's start), intake, sale and exit. */
    public record Member(UUID id, String code, String status, LocalDateTime from, LocalDateTime to, LocalDate intakeDate,
            BigDecimal intakeKg, BigDecimal purchase, LocalDate soldOn, BigDecimal saleKg, BigDecimal salePrice,
            BigDecimal saleAmount, LocalDate exitedOn, String exitType, LocalDate bornOn) {}

    public List<Member> members(UUID farm, UUID lot) {
        return jdbc.query("""
                WITH spans AS (
                    SELECT cattle_id, min(effective_from) AS f,
                        CASE WHEN bool_or(effective_to IS NULL) THEN NULL ELSE max(effective_to) END AS t
                    FROM cattle_batch_memberships WHERE farm_id=? AND production_batch_id=? GROUP BY cattle_id)
                SELECT c.id, c.code, c.status, coalesce(s.f, pb.start_date::timestamp) AS f, s.t,
                    i.entry_date, i.initial_weight_kg, i.purchase_price,
                    st.sold_at::date AS sold_on, si.actual_weight_kg, si.price_per_kg, si.amount,
                    x.exited_at::date AS exited_on, x.exit_type,
                    coalesce(c.birth_date, (i.entry_date - make_interval(months => c.estimated_age_months))::date) AS born_on
                FROM cattle c
                JOIN production_batches pb ON pb.farm_id=c.farm_id AND pb.id=?
                LEFT JOIN spans s ON s.cattle_id=c.id
                LEFT JOIN cattle_intake_records i ON i.farm_id=c.farm_id AND i.cattle_id=c.id
                LEFT JOIN cattle_sale_items si ON si.farm_id=c.farm_id AND si.cattle_id=c.id
                LEFT JOIN sale_transactions st ON st.farm_id=si.farm_id AND st.id=si.sale_transaction_id
                LEFT JOIN cattle_exit_records x ON x.farm_id=c.farm_id AND x.cattle_id=c.id
                WHERE c.farm_id=? AND c.deleted_at IS NULL AND (s.cattle_id IS NOT NULL OR c.production_batch_id=?)
                ORDER BY c.code
                """, (r, n) -> new Member(r.getObject("id", UUID.class), r.getString("code"), r.getString("status"),
                r.getObject("f", LocalDateTime.class), r.getObject("t", LocalDateTime.class), r.getObject("entry_date", LocalDate.class),
                r.getBigDecimal("initial_weight_kg"), r.getBigDecimal("purchase_price"), r.getObject("sold_on", LocalDate.class),
                r.getBigDecimal("actual_weight_kg"), r.getBigDecimal("price_per_kg"), r.getBigDecimal("amount"),
                r.getObject("exited_on", LocalDate.class), r.getString("exit_type"), r.getObject("born_on", LocalDate.class)),
                farm, lot, lot, farm, lot);
    }

    /** The feed logged for the lot, in kg (voided logs left out). */
    public BigDecimal feedKg(UUID farm, UUID lot) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(quantity_kg), 0) FROM daily_feed_logs
                WHERE farm_id=? AND production_batch_id=? AND status='ACTIVE'
                """, BigDecimal.class, farm, lot);
    }

    public record Weigh(UUID cattle, LocalDate on, BigDecimal kg) {}

    public List<Weigh> weighIns(UUID farm, List<UUID> cattle) {
        if (cattle.isEmpty()) return List.of();
        return jdbc.query("""
                SELECT cattle_id, measured_at::date, weight_kg FROM growth_records
                WHERE farm_id=? AND cattle_id = ANY(?::uuid[]) ORDER BY measured_at
                """, (r, n) -> new Weigh(r.getObject(1, UUID.class), r.getObject(2, LocalDate.class), r.getBigDecimal(3)),
                farm, cattle.toArray(UUID[]::new));
    }

    public record Expense(UUID cattle, LocalDate on, BigDecimal amount) {}

    /** The cows' own expenses but their purchase (kept as the intake price). */
    public List<Expense> cowExpenses(UUID farm, List<UUID> cattle) {
        if (cattle.isEmpty()) return List.of();
        return jdbc.query("""
                SELECT cattle_id, incurred_date, amount FROM expense_records
                WHERE farm_id=? AND status='ACTIVE' AND cattle_id = ANY(?::uuid[])
                  AND source_type IS DISTINCT FROM 'INTAKE' AND category <> 'INTAKE'
                """, (r, n) -> new Expense(r.getObject(1, UUID.class), r.getObject(2, LocalDate.class), r.getBigDecimal(3)),
                farm, cattle.toArray(UUID[]::new));
    }

    public List<Expense> lotExpenses(UUID farm, UUID lot) {
        return jdbc.query("SELECT NULL::uuid, incurred_date, amount FROM expense_records WHERE farm_id=? AND status='ACTIVE' AND production_batch_id=?",
                (r, n) -> new Expense(null, r.getObject(2, LocalDate.class), r.getBigDecimal(3)), farm, lot);
    }

    public record Opened(UUID cattle, LocalDate on) {}

    public List<Opened> cases(UUID farm, List<UUID> cattle) {
        if (cattle.isEmpty()) return List.of();
        return jdbc.query("""
                SELECT cattle_id, opened_at::date FROM health_cases
                WHERE farm_id=? AND cattle_id = ANY(?::uuid[]) AND outcome IS DISTINCT FROM 'NOT_SICK'
                """, (r, n) -> new Opened(r.getObject(1, UUID.class), r.getObject(2, LocalDate.class)), farm, cattle.toArray(UUID[]::new));
    }

    public record Plan(LocalDate start, int lengthDays) {}

    public Optional<Plan> plan(UUID farm, UUID lot) {
        return jdbc.query("SELECT start_date, length_days FROM production_batch_care_plans WHERE farm_id=? AND production_batch_id=?",
                (r, n) -> new Plan(r.getObject(1, LocalDate.class), r.getInt(2)), farm, lot).stream().findFirst();
    }

    /** The plan's feed tasks naming a feed: their days and step, kg a head each time (its bags' weight), price a kg. */
    public record FeedTask(int fromDay, int toDay, int everyDays, BigDecimal kgPerHead, BigDecimal pricePerKg) {
        public boolean on(int day) {
            return fromDay <= day && day <= toDay && (day - fromDay) % everyDays == 0;
        }
    }

    public List<FeedTask> feedTasks(UUID farm, UUID lot) {
        return jdbc.query("""
                SELECT (t->>'fromDay')::int, (t->>'toDay')::int, coalesce((t->>'everyDays')::int, 1),
                    (t->>'quantity')::numeric * coalesce(ft.kg_per_unit, 1),
                    ft.reference_price / coalesce(ft.kg_per_unit, 1)
                FROM production_batch_care_plans p
                CROSS JOIN LATERAL jsonb_array_elements(p.tasks) t
                JOIN feed_types ft ON ft.farm_id=p.farm_id AND ft.id=(t->>'feedTypeId')::uuid
                WHERE p.farm_id=? AND p.production_batch_id=? AND t->>'feedTypeId' IS NOT NULL AND t->>'quantity' IS NOT NULL
                """, (r, n) -> new FeedTask(r.getInt(1), r.getInt(2), r.getInt(3), r.getBigDecimal(4), r.getBigDecimal(5)), farm, lot);
    }

    /** The farm's sales grouped by the lot each cow was in when sold, latest first. */
    public List<PricePoint> priceHistory(UUID farm, int limit) {
        return jdbc.query("""
                SELECT m.production_batch_id, pb.name, max(st.sold_at)::date AS sold_on, count(*) AS heads,
                    round(avg(si.actual_weight_kg), 1) AS kg, round(sum(si.amount) / sum(si.actual_weight_kg)) AS price
                FROM cattle_sale_items si
                JOIN sale_transactions st ON st.farm_id=si.farm_id AND st.id=si.sale_transaction_id
                JOIN cattle_batch_memberships m ON m.farm_id=si.farm_id AND m.cattle_id=si.cattle_id AND m.production_batch_id IS NOT NULL
                    AND m.effective_from <= st.sold_at AND (m.effective_to IS NULL OR m.effective_to >= st.sold_at)
                JOIN production_batches pb ON pb.farm_id=m.farm_id AND pb.id=m.production_batch_id
                WHERE si.farm_id=?
                GROUP BY m.production_batch_id, pb.name
                ORDER BY sold_on DESC LIMIT ?
                """, (r, n) -> new PricePoint(r.getObject(1, UUID.class), r.getString(2), r.getObject(3, LocalDate.class),
                r.getInt(4), r.getBigDecimal(5), r.getBigDecimal(6)), farm, limit);
    }
}
