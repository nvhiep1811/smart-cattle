package com.smartcattle.core_service.domain.agent.advice;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.operations.expense.ExpenseRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Snapshot-visibility persistence only; callers retain the farm-first transaction and current-rights policy. */
@Repository
@RequiredArgsConstructor
public class AgentAdviceSourceRepository {
    private final JdbcTemplate jdbc;
    private final ExpenseRepository expenses;

    Actor lockActor(UUID farm, UUID actor) {
        if (jdbc.query("SELECT id FROM farms WHERE id=? AND status='ACTIVE' FOR UPDATE",
                (r, n) -> r.getObject(1, UUID.class), farm).isEmpty()) throw forbidden();
        List<Actor> rows = jdbc.query("""
                SELECT m.id,m.farm_role FROM farm_memberships m JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND u.enabled=true
                  AND u.platform_role IS NULL AND m.farm_role IN ('FARM_OWNER','FIELD_WORKER') FOR SHARE OF m,u
                """, (r, n) -> new Actor(r.getObject(1, UUID.class), "FARM_OWNER".equals(r.getString(2))), farm, actor);
        if (rows.size() != 1) throw forbidden();
        return rows.getFirst();
    }

    void requireSource(UUID farm, UUID actor, String tool, SourceRef source, Actor current) {
        Rule rule = rule(tool, source.resourceType());
        if (rule == null) throw forbidden();
        if (rule.table().equals("farms")) {
            if (!farm.equals(source.resourceId())) throw forbidden();
            return;
        }
        String predicate = rule.predicate();
        List<UUID> present = jdbc.query("SELECT r.id FROM " + rule.table() + " r WHERE r.farm_id=? AND r.id=?"
                + predicate + " FOR SHARE OF r", (r, n) -> r.getObject(1, UUID.class), farm, source.resourceId());
        if (present.isEmpty()) throw forbidden();
        if (rule.assigned() && !current.owner()) {
            List<UUID> assigned = jdbc.query("SELECT id FROM " + rule.table()
                    + " WHERE farm_id=? AND id=? AND assigned_membership_id=? FOR SHARE",
                    (r, n) -> r.getObject(1, UUID.class), farm, source.resourceId(), current.membership());
            if (assigned.isEmpty()) throw forbidden();
        }
        // Owner-only reads: Kho's items, Sổ bệnh's cases and the review queue; a worker sees only their own requests.
        if ((source.resourceType().equals("FEED_TYPE") || source.resourceType().equals("MEDICATION")
                || source.resourceType().equals("HEALTH_CASE") || "review.queue".equals(tool)) && !current.owner())
            throw forbidden();
        if (source.resourceType().equals("FIELD_REQUEST") && !current.owner()
                && jdbc.query("SELECT id FROM field_requests WHERE farm_id=? AND id=? AND requester_membership_id=? FOR SHARE",
                        (r, n) -> r.getObject(1, UUID.class), farm, source.resourceId(), current.membership()).isEmpty())
            throw forbidden();
        if (source.resourceType().equals("EXPENSE_RECORD") && !current.owner()
                && !expenses.visible(farm, source.resourceId(), actor)) throw forbidden();
        if (source.resourceType().equals("NOTIFICATION")) {
            if (jdbc.query("SELECT id FROM notifications WHERE id=? AND farm_id=? AND recipient_user_id=? FOR SHARE",
                    (r, n) -> r.getObject(1, UUID.class), source.resourceId(), farm, actor).isEmpty()) throw forbidden();
        }
    }

    record Actor(UUID membership, boolean owner) { }
    private record Rule(String table, String predicate, boolean assigned) {
        Rule(String table) { this(table, "", false); }
    }
    private static final String LIVE_CATTLE = " AND EXISTS (SELECT 1 FROM cattle c WHERE c.farm_id=r.farm_id AND c.id=r.cattle_id AND c.deleted_at IS NULL)";
    private static Rule rule(String tool, String source) {
        if (tool == null) return null;
        return switch (tool) {
            case "cattle.get", "cattle.list", "cattle.history" -> source.equals("CATTLE") ? new Rule("cattle", " AND r.deleted_at IS NULL", false) : null;
            case "cattle.growth", "growth.report" -> source.equals("GROWTH_RECORD") ? new Rule("growth_records", LIVE_CATTLE, false)
                    : tool.equals("growth.report") && source.equals("FARM") ? new Rule("farms") : null;
            case "barn.list", "barn.get" -> source.equals("BARN") ? new Rule("barns") : null;
            case "production_batch.list", "production_batch.get", "fcr.summary", "fattening.summary" -> source.equals("PRODUCTION_BATCH") ? new Rule("production_batches") : null;
            // A farm on a lot's care calendar (Lịch lô) answers its schedules with the plan's handed-out work.
            case "feeding.schedule.list", "feeding.schedule.get" -> source.equals("FEEDING_SCHEDULE") ? new Rule("feeding_schedules", "", true)
                    : source.equals("WORK_TASK") ? new Rule("work_tasks", "", true) : null;
            case "care.schedule.list", "care.schedule.get" -> source.equals("CARE_SCHEDULE") ? new Rule("care_schedules", "", true)
                    : source.equals("WORK_TASK") ? new Rule("work_tasks", "", true) : null;
            case "vaccination.schedule.list", "vaccination.schedule.get" -> source.equals("VACCINATION_SCHEDULE") ? new Rule("vaccination_schedules", "", true) : null;
            case "work.list", "work.get" -> source.equals("WORK_TASK") ? new Rule("work_tasks", "", true) : null;
            case "stock.list", "stock.get", "stock.ledger" -> source.equals("STOCK_ITEM") ? new Rule("inventory_stock_items")
                    // Kho (inventory movements): the owner's balances by feed type or medication.
                    : tool.equals("stock.list") && source.equals("FEED_TYPE") ? new Rule("feed_types")
                    : tool.equals("stock.list") && source.equals("MEDICATION") ? new Rule("medications") : null;
            case "feeding.log.list", "feeding.log.get" -> source.equals("FEEDING_LOG") ? new Rule("daily_feed_logs") : null;
            case "care.record.list", "care.record.get" -> source.equals("CARE_RECORD") ? new Rule("care_records") : null;
            // A shot given by accepted Tiêm phòng work is a dose row of that task (medication_doses).
            case "vaccination.record.list", "vaccination.record.get" -> source.equals("VACCINATION_RECORD") ? new Rule("vaccination_records")
                    : tool.equals("vaccination.record.list") && source.equals("MEDICATION_DOSE") ? new Rule("medication_doses", LIVE_CATTLE, false) : null;
            case "notifications.list" -> source.equals("NOTIFICATION") ? new Rule("notifications") : null;
            case "health.case.list" -> source.equals("HEALTH_CASE") ? new Rule("health_cases") : null;
            case "review.queue" -> source.equals("WORK_TASK") ? new Rule("work_tasks") : null;
            case "field.request.list" -> source.equals("FIELD_REQUEST") ? new Rule("field_requests") : null;
            case "expense.list", "expense.get" -> source.equals("EXPENSE_RECORD") ? new Rule("expense_records") : null;
            case "sale.plan.list", "sale.plan.get" -> source.equals("SALE_PLAN") ? new Rule("sale_plans") : null;
            case "sale.transaction.list", "sale.transaction.get" -> source.equals("SALE_TRANSACTION") ? new Rule("sale_transactions") : null;
            case "health.record.list", "health.record.get" -> source.equals("HEALTH_RECORD") ? new Rule("health_records") : null;
            case "diagnosis.history" -> source.equals("DIAGNOSIS_RECORD") ? new Rule("diagnosis_records", LIVE_CATTLE, false) : null;
            case "finance.summary", "herd.report", "work.availability" -> source.equals("FARM") ? new Rule("farms") : null;
            case "health.report" -> source.equals("FARM") ? new Rule("farms") : source.equals("HEALTH_RECORD") ? new Rule("health_records") : null;
            case "feeding.report" -> source.equals("FARM") ? new Rule("farms") : source.equals("FEED_LOG") ? new Rule("daily_feed_logs") : null;
            default -> null;
        };
    }
    private static AppException forbidden() { return new AppException(ErrorCode.FORBIDDEN); }
}
