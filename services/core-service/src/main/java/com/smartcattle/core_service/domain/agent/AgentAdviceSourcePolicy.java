package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.AdviceData;
import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.ContextStatus;
import com.smartcattle.core_service.domain.agent.AgentDtos.SourceRef;
import com.smartcattle.core_service.domain.agent.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.operations.expense.ExpenseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.Comparator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Current visibility only; never fetch business values or invoke a mutating read tool. */
@Service
@RequiredArgsConstructor
public class AgentAdviceSourcePolicy {
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private static final Set<String> OWNER_TOOLS = Set.of("finance.summary", "growth.report", "herd.report",
            "health.report", "feeding.report", "sale.plan.list", "sale.plan.get", "sale.transaction.list", "sale.transaction.get", "work.availability");
    private static final Set<String> LIMITATIONS = Set.of("REFERENCE_ONLY", "USER_INPUT_UNVERIFIED", "DATA_TRUNCATED",
            "NO_RECORDED_DATA", "GENERATION_UNAVAILABLE", "VISION_PRELIMINARY", "CONFIDENCE_NOT_CLINICAL",
            "VISION_NEEDS_REVIEW", "VISION_NOT_ASSESSED");
    private final JdbcTemplate jdbc;
    private final ExpenseRepository expenses;

    public AdviceData decode(Object stored) {
        try {
            if (stored == null || JSON.writeValueAsBytes(stored).length > 30000) throw forbidden();
            AdviceData data = stored instanceof AdviceData a ? a : JSON.convertValue(stored, AdviceData.class);
            if (data.generation() == null || data.contextStatus() == null || !Set.of("vi", "en").contains(data.locale())
                    || data.facts().size() > 30 || data.limitations().size() > 10
                    || !LIMITATIONS.containsAll(data.limitations()) || !data.limitations().contains("REFERENCE_ONLY")
                    || data.facts().stream().map(f -> f.id()).distinct().count() != data.facts().size()) throw forbidden();
            if (data.contextStatus() == ContextStatus.GENERAL) {
                if (data.contextTool() != null || data.groundedAt() != null || !data.facts().isEmpty()) throw forbidden();
            } else {
                requireTool(data.contextTool());
                if (data.groundedAt() == null || data.contextStatus() == ContextStatus.NO_DATA && !data.facts().isEmpty()
                        || data.contextStatus() == ContextStatus.RECORDED && data.facts().isEmpty()) throw forbidden();
            }
            return data;
        } catch (AppException e) { throw e; }
        catch (RuntimeException malformed) { throw forbidden(); }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, timeout = 30)
    public void requireActor(UUID farm, UUID actor, String tool) { authorize(farm, actor, tool); }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, timeout = 30)
    public void requireVisible(UUID farm, UUID actor, AdviceData data, List<SourceRef> sources) { check(farm, actor, data, sources); }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireVisibleInTransaction(UUID farm, UUID actor, AdviceData data, List<SourceRef> sources) { check(farm, actor, data, sources); }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, timeout = 30)
    public void requireReadVisible(UUID farm, UUID actor, String tool, Object data, List<SourceRef> sources) {
        requireTool(tool);
        checkSources(farm, actor, tool, readSources(tool, data, sources));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireReadVisibleInTransaction(UUID farm, UUID actor, String tool, Object data, List<SourceRef> sources) {
        requireTool(tool);
        checkSources(farm, actor, tool, readSources(tool, data, sources));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, timeout = 30)
    public void requireHistoryVisible(UUID farm, UUID actor, List<Message> messages) {
        // All protected snapshots share one grant, including cattle reads saved before reply_kind.
        // Acquire the farm lock before source locks and hold it until every check finishes.
        if (messages.stream().noneMatch(m -> isReadSnapshot(m) || m.kind() == ReplyKind.ADVICE && m.data() != null)) return;
        authorize(farm, actor, null);
        for (Message message : messages) {
            if (isReadSnapshot(message))
                requireReadVisibleInTransaction(farm, actor, message.toolName(), message.data(), message.sources());
            else if (message.kind() == ReplyKind.ADVICE && message.data() != null)
                check(farm, actor, decode(message.data()), message.sources());
        }
    }

    private static boolean isReadSnapshot(Message message) {
        return message.kind() == ReplyKind.READ
                || message.kind() == null && message.toolName() != null && message.data() != null;
    }

    /** Older cattle snapshots predate source references; recover IDs from the saved payload, never redispatch. */
    private List<SourceRef> readSources(String tool, Object data, List<SourceRef> sources) {
        if (!Set.of("cattle.get", "cattle.list", "cattle.growth").contains(tool)) return sources;
        try {
            var tree = JSON.valueToTree(data);
            List<SourceRef> derived = new ArrayList<>();
            if ("cattle.get".equals(tool)) {
                derived.add(new SourceRef("CATTLE", UUID.fromString(tree.path("id").asText())));
            } else {
                var items = tree.path("items");
                if (!items.isArray() || items.size() > 10) throw forbidden();
                String type = "cattle.growth".equals(tool) ? "GROWTH_RECORD" : "CATTLE";
                for (var item : items) derived.add(new SourceRef(type, UUID.fromString(item.path("id").asText())));
            }
            if (sources != null && !sources.isEmpty() && !new HashSet<>(sources).equals(new HashSet<>(derived)))
                throw forbidden();
            return derived;
        } catch (AppException exception) { throw exception; }
        catch (RuntimeException malformed) { throw forbidden(); }
    }

    private void check(UUID farm, UUID actor, AdviceData snapshot, List<SourceRef> sources) {
        AdviceData data = decode(snapshot);
        if (sources == null || sources.size() > 10 || sources.stream().anyMatch(s -> s == null || s.resourceId() == null || s.resourceType() == null)
                || new HashSet<>(sources).size() != sources.size()) throw forbidden();
        Set<SourceRef> cited = new HashSet<>();
        for (var fact : data.facts()) {
            if (fact.source() == null) throw forbidden();
            cited.add(fact.source());
        }
        if (!cited.equals(new HashSet<>(sources))) throw forbidden();
        checkSources(farm, actor, data.contextTool(), sources);
    }

    private void checkSources(UUID farm, UUID actor, String tool, List<SourceRef> sources) {
        if (sources == null || sources.size() > 10 || sources.stream().anyMatch(s -> s == null || s.resourceId() == null || s.resourceType() == null)
                || new HashSet<>(sources).size() != sources.size()) throw forbidden();
        Actor current = authorize(farm, actor, tool);
        for (SourceRef source : sources.stream().sorted(Comparator.comparing(SourceRef::resourceType)
                .thenComparing(SourceRef::resourceId)).toList()) {
            Rule rule = rule(tool, source.resourceType());
            if (rule == null) throw forbidden();
            if (rule.table().equals("farms")) {
                if (!farm.equals(source.resourceId())) throw forbidden();
                continue;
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
            if (source.resourceType().equals("EXPENSE_RECORD") && !current.owner()
                    && !expenses.visible(farm, source.resourceId(), actor)) throw forbidden();
            if (source.resourceType().equals("NOTIFICATION")) {
                if (jdbc.query("SELECT id FROM notifications WHERE id=? AND farm_id=? AND recipient_user_id=? FOR SHARE",
                        (r, n) -> r.getObject(1, UUID.class), source.resourceId(), farm, actor).isEmpty()) throw forbidden();
            }
        }
    }

    private Actor authorize(UUID farm, UUID actor, String tool) {
        if (farm == null || actor == null) throw forbidden();
        if (tool != null) requireTool(tool);
        if (jdbc.query("SELECT id FROM farms WHERE id=? AND status='ACTIVE' FOR UPDATE",
                (r, n) -> r.getObject(1, UUID.class), farm).isEmpty()) throw forbidden();
        List<Actor> rows = jdbc.query("""
                SELECT m.id,m.farm_role FROM farm_memberships m JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND u.enabled=true
                  AND u.platform_role IS NULL AND m.farm_role IN ('FARM_OWNER','FIELD_WORKER') FOR SHARE OF m,u
                """, (r, n) -> new Actor(r.getObject(1, UUID.class), "FARM_OWNER".equals(r.getString(2))), farm, actor);
        if (rows.size() != 1 || tool != null && OWNER_TOOLS.contains(tool) && !rows.getFirst().owner()) throw forbidden();
        return rows.getFirst();
    }
    private static void requireTool(String tool) {
        if (tool == null || !(Set.of("cattle.get", "cattle.list", "cattle.growth", "cattle.history").contains(tool)
                || AgentCatalogReadTools.supports(tool) || AgentOperationsReadTools.supports(tool)
                || AgentFarmReportReadTools.supports(tool))) throw forbidden();
    }
    private record Actor(UUID membership, boolean owner) { }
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
            case "production_batch.list", "production_batch.get", "fcr.summary" -> source.equals("PRODUCTION_BATCH") ? new Rule("production_batches") : null;
            case "feeding.schedule.list", "feeding.schedule.get" -> source.equals("FEEDING_SCHEDULE") ? new Rule("feeding_schedules", "", true) : null;
            case "care.schedule.list", "care.schedule.get" -> source.equals("CARE_SCHEDULE") ? new Rule("care_schedules", "", true) : null;
            case "vaccination.schedule.list", "vaccination.schedule.get" -> source.equals("VACCINATION_SCHEDULE") ? new Rule("vaccination_schedules", "", true) : null;
            case "work.list", "work.get" -> source.equals("WORK_TASK") ? new Rule("work_tasks", "", true) : null;
            case "feeding.log.list", "feeding.log.get" -> source.equals("FEEDING_LOG") ? new Rule("daily_feed_logs") : null;
            case "care.record.list", "care.record.get" -> source.equals("CARE_RECORD") ? new Rule("care_records") : null;
            case "vaccination.record.list", "vaccination.record.get" -> source.equals("VACCINATION_RECORD") ? new Rule("vaccination_records") : null;
            case "notifications.list" -> source.equals("NOTIFICATION") ? new Rule("notifications") : null;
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
