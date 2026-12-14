package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanWithFormulaDto;
import com.smartcattle.core_service.domain.subscription.dto.ChangeServicePlanStatusRequest;
import com.smartcattle.core_service.domain.subscription.dto.CreateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.FixedPlanConfigDto;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.PeriodPriceDto;
import com.smartcattle.core_service.domain.subscription.dto.InvalidPlanFields;
import com.smartcattle.core_service.domain.subscription.dto.PlanFormulaRequests;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPolicy;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPricing;
import com.smartcattle.core_service.domain.subscription.pricing.PlanFormula;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class ServicePlanAdminRepository {
    private static final String ADMIN_PLANS = """
            SELECT p.id, p.code, p.name, p.price, p.currency, p.billing_period_months,
                   p.is_default, p.features, p.limits, p.status, p.version,
                   p.entitlement_policy, p.entitlement_policy_revision, p.formula, p.formula_revision,
                   p.pricing_model, p.tier_rank, p.fixed_policy, p.fixed_policy_revision,
                   (EXISTS(SELECT 1 FROM owner_plan_terms fs WHERE fs.service_plan_id = p.id)
                     OR EXISTS(SELECT 1 FROM subscription_orders so WHERE so.plan_id = p.id)) AS has_subscription_history
            FROM service_plans p
            """;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final EntitlementPolicyCodec policyCodec;
    private final Validator validator;

    /** Serialize plan mutations before checking current administrator authority; retain both locks through commit. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForMutation(UUID id) {
        lock(id);
    }

    public List<AdminServicePlanWithFormulaDto> findAll() {
        Map<UUID, List<PeriodPriceDto>> periodsByPlan = loadAllPeriodPrices();
        return jdbc.query(ADMIN_PLANS + "ORDER BY p.is_default DESC, COALESCE(p.tier_rank, 999) ASC, p.code ASC",
                (rs, row) -> mapPlanWithFormula(rs, periodsByPlan));
    }

    public AdminServicePlanWithFormulaDto findById(UUID id) {
        return findPlanWithFormula(id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AdminServicePlanWithFormulaDto updateFormula(UUID id, long expectedRevision, PlanFormula formula, UUID actor) {
        var before = findPlanWithFormula(id);
        try {
            int updated = jdbc.update("""
                    UPDATE service_plans SET formula=?::jsonb, formula_revision=formula_revision+1
                    WHERE id=? AND formula_revision=?
                    """, json.writeValueAsString(formula), id, expectedRevision);
            if (updated != 1) throw new AppException(ErrorCode.CONFLICT, "The service plan formula revision is stale");
            var after = findPlanWithFormula(id);
            writeAudit(id, actor, "UPDATE_FORMULA", Map.of("before", before, "after", after));
            return after;
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode service plan formula", exception);
        }
    }

    private AdminServicePlanWithFormulaDto findPlanWithFormula(UUID id) {
        Map<UUID, List<PeriodPriceDto>> periodsByPlan = Map.of(id, loadPeriodPricesForPlan(id));
        return jdbc.query(ADMIN_PLANS + "WHERE p.id=?", (rs, row) -> mapPlanWithFormula(rs, periodsByPlan), id)
                .stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.SERVICE_PLAN_NOT_FOUND));
    }

    private Map<UUID, List<PeriodPriceDto>> loadAllPeriodPrices() {
        Map<UUID, List<PeriodPriceDto>> result = new LinkedHashMap<>();
        jdbc.query("""
                SELECT service_plan_id, billing_period_months, price_vnd, currency, status, price_revision
                FROM service_plan_period_prices
                ORDER BY service_plan_id, billing_period_months ASC
                """, rs -> {
            UUID planId = rs.getObject("service_plan_id", UUID.class);
            result.computeIfAbsent(planId, k -> new ArrayList<>()).add(new PeriodPriceDto(
                    rs.getInt("billing_period_months"),
                    rs.getLong("price_vnd"),
                    rs.getString("currency"),
                    rs.getString("status"),
                    rs.getLong("price_revision")));
        });
        return result;
    }

    private List<PeriodPriceDto> loadPeriodPricesForPlan(UUID planId) {
        return jdbc.query("""
                SELECT billing_period_months, price_vnd, currency, status, price_revision
                FROM service_plan_period_prices
                WHERE service_plan_id = ?
                ORDER BY billing_period_months ASC
                """, (rs, row) -> new PeriodPriceDto(
                rs.getInt("billing_period_months"),
                rs.getLong("price_vnd"),
                rs.getString("currency"),
                rs.getString("status"),
                rs.getLong("price_revision")), planId);
    }

    private AdminServicePlanWithFormulaDto mapPlanWithFormula(ResultSet rs,
                                                              Map<UUID, List<PeriodPriceDto>> periodsByPlan)
            throws SQLException {
        UUID planId = rs.getObject("id", UUID.class);
        var plan = mapAdminPlan(planId, rs.getString("code"),
                rs.getString("name"), rs.getBigDecimal("price"), rs.getString("currency"),
                rs.getObject("billing_period_months", Integer.class), rs.getBoolean("is_default"),
                rs.getString("features"), rs.getString("limits"), rs.getString("status"),
                rs.getLong("version"), rs.getString("entitlement_policy"), rs.getLong("entitlement_policy_revision"),
                rs.getBoolean("has_subscription_history"));
        String rawFormula = rs.getString("formula");
        FixedPlanConfigDto fixedConfig = buildFixedConfig(
                rs.getString("pricing_model"),
                rs.getObject("tier_rank", Integer.class),
                rs.getString("fixed_policy"),
                rs.getLong("fixed_policy_revision"),
                periodsByPlan.getOrDefault(planId, List.of()));
        try {
            PlanFormula formula = rawFormula == null ? null : json.readValue(rawFormula, PlanFormula.class);
            return new AdminServicePlanWithFormulaDto(plan, formula, rs.getLong("formula_revision"), fixedConfig);
        } catch (JsonProcessingException exception) {
            throw new SQLException("Invalid service plan formula", exception);
        }
    }

    private FixedPlanConfigDto buildFixedConfig(String pricingModel, Integer tierRank, String rawFixedPolicy,
                                                long fixedPolicyRevision, List<PeriodPriceDto> periods) {
        FixedPlanPolicy fixedPolicy = rawFixedPolicy == null ? null
                : FixedPlanPolicy.fromEntitlementPolicy(policyCodec.decode(rawFixedPolicy));
        PeriodPriceDto monthly = null;
        PeriodPriceDto yearly = null;
        for (PeriodPriceDto p : periods) {
            if (p.billingPeriodMonths() == FixedPlanPricing.MONTHLY_PERIOD) monthly = p;
            if (p.billingPeriodMonths() == FixedPlanPricing.YEARLY_PERIOD) yearly = p;
        }
        FixedPlanPricing.PeriodSavings savings = (monthly != null && yearly != null)
                ? FixedPlanPricing.savings(monthly.priceVnd(), yearly.priceVnd())
                : null;
        return new FixedPlanConfigDto(pricingModel, tierRank, fixedPolicy, fixedPolicyRevision,
                monthly, yearly, savings);
    }

    public AdminServicePlanDto createDraft(CreateServicePlanRequest request, UUID actor) {
        requireFormulaPricing(request);
        BigDecimal price = BigDecimal.ZERO;
        int period = 12;
        UUID id = UUID.randomUUID();
        try {
            int inserted = jdbc.update("""
                    INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,features,limits,is_default,status)
                    VALUES (?,?,?,?,?,?,?::jsonb,?::jsonb,false,'DISABLED')
                    ON CONFLICT (code) DO NOTHING
                    """, id, request.code(), request.name().strip(), price, request.currency(),
                    period, json.writeValueAsString(request.features()), json.writeValueAsString(request.limits()));
            if (inserted == 0) throw new AppException(ErrorCode.CONFLICT, "Service plan code already exists");
            jdbc.update("""
                    INSERT INTO service_plan_audit_logs(id,plan_id,actor_id,action,detail)
                    VALUES (?,?,?,'CREATE_DRAFT',?::jsonb)
                    """, UUID.randomUUID(), id, actor, json.writeValueAsString(request));
            return new AdminServicePlanDto(new ServicePlanDto(id, request.code(), request.name().strip(),
                    price, request.currency(), period, false,
                    new ArrayList<>(request.features()), Map.copyOf(request.limits()), 0), "DISABLED", 0);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode service plan configuration", exception);
        }
    }

    public AdminServicePlanDto updateDraft(UUID id, long expectedVersion, CreateServicePlanRequest request, UUID actor) {
        requireFormulaPricing(request);
        PlanState before = lock(id);
        assertVersion(before, expectedVersion);
        assertEditable(before, request.code());
        if (hasSubscriptionHistory(id)) {
            throw new AppException(ErrorCode.CONFLICT, "A subscribed service plan cannot be edited");
        }

        try {
            int updated = jdbc.update("""
                UPDATE service_plans
                SET name=?, features=?::jsonb, limits=?::jsonb, version=version+1
                WHERE id=? AND version=?
                """, request.name().strip(), json.writeValueAsString(request.features()),
                json.writeValueAsString(request.limits()), id, expectedVersion);
            if (updated != 1) throw new AppException(ErrorCode.CONFLICT, "Service plan was changed by another administrator");
            PlanState after = lock(id);
            writeAudit(id, actor, "UPDATE_DRAFT", auditDetail(before, after));
            return after.toDto(json, policyCodec, false);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode service plan configuration", exception);
        }
    }

    public AdminServicePlanDto changeStatus(UUID id, long expectedVersion, ChangeServicePlanStatusRequest request, UUID actor) {
        PlanState before = lock(id);
        assertVersion(before, expectedVersion);
        if (before.defaultPlan()) {
            throw new AppException(ErrorCode.CONFLICT, "The default service plan is protected");
        }
        if (before.status().equals(request.status())) return before.toDto(json, policyCodec, hasSubscriptionHistory(id));
        BigDecimal catalogPrice = null;
        Integer catalogPeriod = null;
        if ("ACTIVE".equals(request.status())) {
            if ("FIXED_PERIOD".equals(before.pricingModel())) {
                PeriodPriceDto summary = fixedCatalogSummaryForPublication(before);
                catalogPrice = BigDecimal.valueOf(summary.priceVnd());
                catalogPeriod = summary.billingPeriodMonths();
            } else {
                catalogPrice = formulaCatalogPrice(before, formulaForPublication(id));
                catalogPeriod = 12;
            }
        }

        int updated = jdbc.update("""
                UPDATE service_plans SET status=?, price=COALESCE(?,price),
                    billing_period_months=COALESCE(?,billing_period_months), version=version+1
                WHERE id=? AND version=?
                """, request.status(), catalogPrice, catalogPeriod, id, expectedVersion);
        if (updated != 1) throw new AppException(ErrorCode.CONFLICT, "Service plan was changed by another administrator");
        PlanState after = lock(id);
        writeAudit(id, actor, "CHANGE_STATUS", auditDetail(before, after));
        return after.toDto(json, policyCodec, hasSubscriptionHistory(id));
    }

    private PlanFormula formulaForPublication(UUID id) {
        String stored = jdbc.queryForObject("SELECT formula::text FROM service_plans WHERE id=?", String.class, id);
        if (stored == null) throw new InvalidPlanFields("formula", "Save a valid formula before publishing");
        try {
            var formula = json.readValue(stored, PlanFormulaRequests.Formula.class);
            Map<String, String> fields = new LinkedHashMap<>();
            for (var violation : validator.validate(formula)) {
                fields.put("formula." + violation.getPropertyPath(), violation.getMessage());
            }
            if (!fields.isEmpty()) throw new InvalidPlanFields(fields);
            return formula.toFormula();
        } catch (JsonProcessingException ex) {
            throw new InvalidPlanFields("formula", "Save a valid formula before publishing");
        }
    }

    private BigDecimal formulaCatalogPrice(PlanState plan, PlanFormula formula) {
        if (!"VND".equals(plan.currency())) throw new AppException(ErrorCode.CONFLICT, "Formula plans require VND currency");
        int smallestHerd = formula.freeCows() > 0 ? 1 : formula.stepCows();
        try {
            BigDecimal price = BigDecimal.valueOf(formula.quote(smallestHerd).priceVnd());
            if (price.precision() <= 17) return price;
        } catch (ArithmeticException failure) {
            throw new InvalidPlanFields("formula", "The price or allowance exceeds the supported range");
        }
        throw new InvalidPlanFields("formula.perCowVnd", "The price exceeds the supported range");
    }

    private PeriodPriceDto fixedCatalogSummaryForPublication(PlanState plan) {
        if (!"VND".equals(plan.currency())) {
            throw new AppException(ErrorCode.CONFLICT, "Fixed period plans require VND currency");
        }
        if (plan.fixedPolicy() == null || plan.fixedPolicyRevision() <= 0) {
            throw new InvalidPlanFields("policy", "Save a valid fixed plan policy before publishing");
        }
        FixedPlanPolicy.fromEntitlementPolicy(policyCodec.decode(plan.fixedPolicy())).validate();
        List<PeriodPriceDto> periods = loadPeriodPricesForPlan(plan.id());
        PeriodPriceDto monthly = null;
        PeriodPriceDto yearly = null;
        for (PeriodPriceDto p : periods) {
            if (!"ACTIVE".equals(p.status())) continue;
            if (p.priceVnd() <= 0L) {
                throw new InvalidPlanFields("priceVnd", "Active paid period price must be greater than 0 VND");
            }
            if (p.billingPeriodMonths() == FixedPlanPricing.MONTHLY_PERIOD) monthly = p;
            if (p.billingPeriodMonths() == FixedPlanPricing.YEARLY_PERIOD) yearly = p;
        }
        if (monthly != null) return monthly;
        if (yearly != null) return yearly;
        throw new InvalidPlanFields("monthly", "Activate at least one paid billing period before publishing");
    }

    private PlanState lock(UUID id) {
        return jdbc.query("""
                SELECT id, code, name, price, currency, billing_period_months,
                       is_default, features, limits, status, version, entitlement_policy, entitlement_policy_revision,
                       pricing_model, fixed_policy, fixed_policy_revision
                FROM service_plans WHERE id=? FOR UPDATE
                """, (rs, row) -> new PlanState(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getString("name"), rs.getBigDecimal("price"), rs.getString("currency"),
                rs.getObject("billing_period_months", Integer.class), rs.getBoolean("is_default"),
                rs.getString("features"), rs.getString("limits"), rs.getString("status"),
                rs.getLong("version"), rs.getString("entitlement_policy"), rs.getLong("entitlement_policy_revision"),
                rs.getString("pricing_model"), rs.getString("fixed_policy"), rs.getLong("fixed_policy_revision")), id)
                .stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.SERVICE_PLAN_NOT_FOUND));
    }

    private boolean hasSubscriptionHistory(UUID planId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT EXISTS(SELECT 1 FROM owner_plan_terms WHERE service_plan_id=?)
                    OR EXISTS(SELECT 1 FROM subscription_orders WHERE plan_id=?)
                """, Boolean.class, planId, planId));
    }

    private void assertVersion(PlanState plan, long expectedVersion) {
        if (plan.version() != expectedVersion) {
            throw new AppException(ErrorCode.CONFLICT, "Service plan was changed by another administrator");
        }
    }

    /**
     * The display name alone, on any plan (sold, default or not): paid snapshots and orders keep their own copy of the
     * offer, so price, period, code and limits are never rewritten here.
     */
    public AdminServicePlanDto rename(UUID id, long expectedVersion, String name, UUID actor) {
        PlanState before = lock(id);
        assertVersion(before, expectedVersion);
        if (before.name().equals(name)) return before.toDto(json, policyCodec, hasSubscriptionHistory(id));
        int updated = jdbc.update("UPDATE service_plans SET name=?, version=version+1 WHERE id=? AND version=?",
                name, id, expectedVersion);
        if (updated != 1) throw new AppException(ErrorCode.CONFLICT, "Service plan was changed by another administrator");
        PlanState after = lock(id);
        writeAudit(id, actor, "RENAME", auditDetail(before, after));
        return after.toDto(json, policyCodec, hasSubscriptionHistory(id));
    }

    private void assertEditable(PlanState plan, String requestCode) {
        if (plan.defaultPlan() || !"DISABLED".equals(plan.status())) {
            throw new AppException(ErrorCode.CONFLICT, "Only an unpublished non-default plan can be edited");
        }
        if (!plan.code().equals(requestCode)) {
            throw new AppException(ErrorCode.CONFLICT, "Service plan code cannot be changed");
        }
    }

    private static void requireFormulaPricing(CreateServicePlanRequest request) {
        if (request.price() != null) throw new InvalidPlanFields("price", "Set prices in the plan formula");
        if (request.billingPeriodMonths() != null) {
            throw new InvalidPlanFields("billingPeriodMonths", "Formula plans are annual");
        }
    }

    private void writeAudit(UUID planId, UUID actor, String action, Map<String, Object> detail) {
        try {
            jdbc.update("""
                    INSERT INTO service_plan_audit_logs(id,plan_id,actor_id,action,detail)
                    VALUES (?,?,?, ?,?::jsonb)
                    """, UUID.randomUUID(), planId, actor, action, json.writeValueAsString(detail));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode service plan audit", exception);
        }
    }

    private Map<String, Object> auditDetail(PlanState before, PlanState after) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", before.asAuditMap(json));
        detail.put("after", after.asAuditMap(json));
        return detail;
    }

    private AdminServicePlanDto mapAdminPlan(UUID id, String code, String name, BigDecimal price,
                                             String currency, Integer period, boolean defaultPlan, String features,
                                             String limits, String status, long version, String policy, long revision,
                                             boolean hasHistory) throws SQLException {
        try {
            return new AdminServicePlanDto(new ServicePlanDto(id, code, name, price, currency, period, defaultPlan,
                    json.readValue(features, new TypeReference<List<Object>>() {}),
                    json.readValue(limits, new TypeReference<Map<String, Object>>() {}), version), status, version)
                    .withPolicy(policy == null ? null : policyCodec.decode(policy), revision)
                    .withSubscriptionHistory(hasHistory);
        } catch (JsonProcessingException exception) {
            throw new SQLException("Invalid service plan metadata", exception);
        }
    }

    private record PlanState(UUID id, String code, String name, BigDecimal price, String currency,
                             Integer billingPeriodMonths, boolean defaultPlan, String features, String limits,
                             String status, long version, String policy, long revision,
                             String pricingModel, String fixedPolicy, long fixedPolicyRevision) {
        AdminServicePlanDto toDto(ObjectMapper mapper, EntitlementPolicyCodec codec, boolean hasHistory) {
            try {
                return new AdminServicePlanDto(new ServicePlanDto(id, code, name, price, currency,
                        billingPeriodMonths, defaultPlan, mapper.readValue(features, new TypeReference<List<Object>>() {}),
                        mapper.readValue(limits, new TypeReference<Map<String, Object>>() {}), version), status, version)
                        .withPolicy(policy == null ? null : codec.decode(policy), revision)
                        .withSubscriptionHistory(hasHistory);
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("Invalid service plan metadata", exception);
            }
        }

        Map<String, Object> asAuditMap(ObjectMapper mapper) {
            try {
                Map<String, Object> plan = new LinkedHashMap<>();
                plan.put("id", id);
                plan.put("code", code);
                plan.put("name", name);
                plan.put("price", price);
                plan.put("currency", currency);
                plan.put("billingPeriodMonths", billingPeriodMonths);
                plan.put("defaultPlan", defaultPlan);
                plan.put("features", mapper.readValue(features, new TypeReference<List<Object>>() {}));
                plan.put("limits", mapper.readValue(limits, new TypeReference<Map<String, Object>>() {}));
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("plan", plan);
                result.put("status", status);
                result.put("version", version);
                return result;
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("Invalid service plan metadata", exception);
            }
        }
    }
}
