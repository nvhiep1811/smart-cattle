package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.AdminServicePlanWithFormulaDto;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.PeriodInput;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.PeriodPriceDto;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.UpdateFixedPricingRequest;
import com.smartcattle.core_service.domain.subscription.dto.InvalidPlanFields;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.pricing.FixedPlanPricing;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence for fixed-period (1-month / 12-month) plan pricing, versioned v4 window policy, and audit history.
 */
@Repository
@RequiredArgsConstructor
public class ServicePlanFixedAdminRepository {
    private static final Set<String> VALID_PERIOD_STATUSES = Set.of("DRAFT", "ACTIVE", "DISABLED");

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final EntitlementPolicyCodec policyCodec;
    private final ServicePlanAdminRepository plans;

    @Transactional(propagation = Propagation.MANDATORY)
    public AdminServicePlanWithFormulaDto updateFixedPricing(UUID id, UpdateFixedPricingRequest request, UUID actor) {
        var before = plans.findById(id);
        PlanRow locked = lockPlan(id);
        if (locked.fixedPolicyRevision() != request.expectedRevision()) {
            throw new AppException(ErrorCode.CONFLICT, "The service plan fixed pricing revision is stale");
        }
        if (!"VND".equals(locked.currency())) {
            throw new AppException(ErrorCode.CONFLICT, "Fixed period plans require VND currency");
        }
        validatePeriodInput("monthly", request.monthly(), locked.defaultPlan());
        validatePeriodInput("yearly", request.yearly(), locked.defaultPlan());

        String encodedPolicy = policyCodec.encode(request.policy().toEntitlementPolicy());
        boolean becomeFixed = Boolean.TRUE.equals(request.switchToFixedModel());
        String targetModel = becomeFixed ? "FIXED_PERIOD" : locked.pricingModel();

        if (request.monthly() != null) {
            upsertPeriodPrice(id, FixedPlanPricing.MONTHLY_PERIOD, request.monthly(), actor);
        }
        if (request.yearly() != null) {
            upsertPeriodPrice(id, FixedPlanPricing.YEARLY_PERIOD, request.yearly(), actor);
        }

        List<PeriodPriceDto> periods = loadPeriodPrices(id);
        BigDecimal displayPrice = null;
        Integer displayPeriod = null;
        if ("FIXED_PERIOD".equals(targetModel)) {
            if ("ACTIVE".equals(locked.status())) {
                PeriodPriceDto summary = pickActiveDisplayPeriod(locked.defaultPlan(), periods);
                displayPrice = summary == null ? BigDecimal.ZERO : BigDecimal.valueOf(summary.priceVnd());
                displayPeriod = summary == null ? null : summary.billingPeriodMonths();
            } else if (locked.defaultPlan()) {
                displayPrice = BigDecimal.ZERO;
            }
        }

        int updated = jdbc.update("""
                UPDATE service_plans
                SET pricing_model = ?,
                    tier_rank = COALESCE(?, tier_rank),
                    fixed_policy = ?::jsonb,
                    fixed_policy_revision = fixed_policy_revision + 1,
                    price = COALESCE(?, price),
                    billing_period_months = CASE WHEN ?::int IS NOT NULL THEN ?::int ELSE billing_period_months END
                WHERE id = ? AND fixed_policy_revision = ?
                """,
                targetModel,
                request.tierRank(),
                encodedPolicy,
                displayPrice,
                displayPeriod,
                displayPeriod,
                id,
                request.expectedRevision());
        if (updated != 1) {
            throw new AppException(ErrorCode.CONFLICT, "The service plan fixed pricing revision is stale");
        }

        var after = plans.findById(id);
        Map<String, Object> audit = new LinkedHashMap<>();
        audit.put("before", before);
        audit.put("after", after);
        try {
            jdbc.update("""
                    INSERT INTO service_plan_audit_logs(id, plan_id, actor_id, action, detail)
                    VALUES (?, ?, ?, 'UPDATE_FIXED_PRICING', ?::jsonb)
                    """, UUID.randomUUID(), id, actor, json.writeValueAsString(audit));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot encode fixed pricing audit", ex);
        }
        return after;
    }

    public List<PeriodPriceDto> loadPeriodPrices(UUID planId) {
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

    private void upsertPeriodPrice(UUID planId, int months, PeriodInput input, UUID actor) {
        jdbc.update("""
                INSERT INTO service_plan_period_prices(
                    id, service_plan_id, billing_period_months, price_vnd, currency, status, price_revision, updated_by, updated_at)
                VALUES (?, ?, ?, ?, 'VND', ?, 1, ?, CURRENT_TIMESTAMP)
                ON CONFLICT (service_plan_id, billing_period_months)
                DO UPDATE SET
                    price_vnd = EXCLUDED.price_vnd,
                    status = EXCLUDED.status,
                    price_revision = service_plan_period_prices.price_revision + 1,
                    updated_by = EXCLUDED.updated_by,
                    updated_at = CURRENT_TIMESTAMP
                """, UUID.randomUUID(), planId, months, input.priceVnd(), input.status(), actor);
    }

    private void validatePeriodInput(String field, PeriodInput input, boolean defaultPlan) {
        if (input == null) return;
        FixedPlanPricing.validatePriceVnd(input.priceVnd());
        if (!VALID_PERIOD_STATUSES.contains(input.status())) {
            throw new InvalidPlanFields(field + ".status", "Status must be DRAFT, ACTIVE, or DISABLED");
        }
        if (defaultPlan && input.priceVnd() != 0L) {
            throw new InvalidPlanFields(field + ".priceVnd", "Default free plan price must be 0 VND");
        }
        if (!defaultPlan && "ACTIVE".equals(input.status()) && input.priceVnd() <= 0L) {
            throw new InvalidPlanFields(field + ".priceVnd", "Active paid period price must be greater than 0 VND");
        }
    }

    private PeriodPriceDto pickActiveDisplayPeriod(boolean defaultPlan, List<PeriodPriceDto> periods) {
        if (defaultPlan) {
            return null;
        }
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
        throw new InvalidPlanFields("monthly", "An active paid fixed plan requires at least one ACTIVE period price");
    }

    private PlanRow lockPlan(UUID id) {
        return jdbc.query("""
                SELECT id, currency, is_default, status, pricing_model, fixed_policy_revision
                FROM service_plans
                WHERE id = ?
                FOR UPDATE
                """, (rs, row) -> new PlanRow(
                rs.getObject("id", UUID.class),
                rs.getString("currency"),
                rs.getBoolean("is_default"),
                rs.getString("status"),
                rs.getString("pricing_model"),
                rs.getLong("fixed_policy_revision")), id)
                .stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.SERVICE_PLAN_NOT_FOUND));
    }

    private record PlanRow(UUID id, String currency, boolean defaultPlan, String status,
                           String pricingModel, long fixedPolicyRevision) {}
}
