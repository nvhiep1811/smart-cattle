package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.dto.CatalogServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.PeriodOfferDto;
import com.smartcattle.core_service.domain.subscription.dto.PlanFormulaRequests.Formula;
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
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ServicePlanCatalogRepository {
    private static final int ANNUAL_MONTHS = 12;
    // The public listing uses the self-service limits of OwnerPurchaseService.
    private static final int MAX_HERD_SIZE = 1_000;
    private static final long MAX_TERM_PRICE_VND = 999_999_999_999L;

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Validator validator;
    private final EntitlementPolicyCodec policyCodec;

    public List<CatalogServicePlanDto> findPublished() {
        Map<UUID, List<PeriodOfferDto>> activePeriodsByPlan = loadActivePeriodOffers();
        return jdbc.query("""
                SELECT id, code, name, price, currency, is_default, features, version,
                       formula, formula_revision, pricing_model, tier_rank, fixed_policy, fixed_policy_revision
                FROM service_plans
                WHERE status='ACTIVE' AND currency='VND'
                  AND (
                    (pricing_model='LEGACY_FORMULA' AND formula IS NOT NULL AND formula_revision>0)
                    OR (pricing_model='FIXED_PERIOD' AND fixed_policy IS NOT NULL AND fixed_policy_revision>0)
                  )
                ORDER BY is_default DESC, COALESCE(tier_rank, 999) ASC, code ASC
                """, (row, index) -> mapPublished(row, activePeriodsByPlan))
                .stream().filter(Objects::nonNull).toList();
    }

    private Map<UUID, List<PeriodOfferDto>> loadActivePeriodOffers() {
        Map<UUID, List<PeriodOfferDto>> offers = new LinkedHashMap<>();
        jdbc.query("""
                SELECT service_plan_id, billing_period_months, price_vnd, currency, price_revision
                FROM service_plan_period_prices
                WHERE status = 'ACTIVE'
                ORDER BY service_plan_id, billing_period_months ASC
                """, rs -> {
            UUID planId = rs.getObject("service_plan_id", UUID.class);
            offers.computeIfAbsent(planId, k -> new ArrayList<>()).add(new PeriodOfferDto(
                    rs.getInt("billing_period_months"),
                    rs.getLong("price_vnd"),
                    rs.getString("currency"),
                    rs.getLong("price_revision")));
        });
        return offers;
    }

    private CatalogServicePlanDto mapPublished(ResultSet row,
                                               Map<UUID, List<PeriodOfferDto>> activePeriodsByPlan) throws SQLException {
        String pricingModel = row.getString("pricing_model");
        if ("FIXED_PERIOD".equals(pricingModel)) {
            return mapFixedPublished(row, activePeriodsByPlan);
        }
        return mapLegacyFormulaPublished(row);
    }

    private CatalogServicePlanDto mapFixedPublished(ResultSet row,
                                                    Map<UUID, List<PeriodOfferDto>> activePeriodsByPlan)
            throws SQLException {
        UUID id = row.getObject("id", UUID.class);
        boolean defaultPlan = row.getBoolean("is_default");
        FixedPlanPolicy fixedPolicy;
        try {
            fixedPolicy = FixedPlanPolicy.fromEntitlementPolicy(policyCodec.decode(row.getString("fixed_policy")));
            fixedPolicy.validate();
        } catch (RuntimeException invalid) {
            return null;
        }
        List<Object> features;
        try {
            features = json.readValue(row.getString("features"), new TypeReference<List<Object>>() {});
        } catch (JsonProcessingException failure) {
            throw new SQLException("Invalid service plan metadata", failure);
        }
        Integer tierRank = row.getObject("tier_rank", Integer.class);
        if (defaultPlan) {
            return new CatalogServicePlanDto(
                    id, row.getString("code"), row.getString("name"),
                    BigDecimal.ZERO.setScale(row.getBigDecimal("price").scale()),
                    row.getString("currency"), null, true, features, row.getLong("version"),
                    false, null, 0, "FIXED_PERIOD", tierRank, fixedPolicy, List.of(), null);
        }

        List<PeriodOfferDto> paidPeriods = activePeriodsByPlan.getOrDefault(id, List.of()).stream()
                .filter(p -> p.priceVnd() > 0L && p.priceVnd() <= MAX_TERM_PRICE_VND)
                .toList();
        if (paidPeriods.isEmpty()) {
            return null;
        }
        PeriodOfferDto monthly = paidPeriods.stream()
                .filter(p -> p.billingPeriodMonths() == FixedPlanPricing.MONTHLY_PERIOD)
                .findFirst().orElse(null);
        PeriodOfferDto yearly = paidPeriods.stream()
                .filter(p -> p.billingPeriodMonths() == FixedPlanPricing.YEARLY_PERIOD)
                .findFirst().orElse(null);
        PeriodOfferDto primary = monthly != null ? monthly : yearly;
        FixedPlanPricing.PeriodSavings savings = (monthly != null && yearly != null)
                ? FixedPlanPricing.savings(monthly.priceVnd(), yearly.priceVnd())
                : null;
        return new CatalogServicePlanDto(
                id, row.getString("code"), row.getString("name"),
                BigDecimal.valueOf(primary.priceVnd()).setScale(row.getBigDecimal("price").scale()),
                row.getString("currency"), primary.billingPeriodMonths(), false, features,
                row.getLong("version"), true, null, 0, "FIXED_PERIOD", tierRank, fixedPolicy,
                paidPeriods, savings);
    }

    private CatalogServicePlanDto mapLegacyFormulaPublished(ResultSet row) throws SQLException {
        var offer = readFormulaOffer(row.getString("formula"));
        if (offer == null) return null;
        boolean defaultPlan = row.getBoolean("is_default");
        var price = BigDecimal.valueOf(offer.priceVnd()).setScale(row.getBigDecimal("price").scale());
        try {
            return new CatalogServicePlanDto(row.getObject("id", UUID.class), row.getString("code"),
                    row.getString("name"), price, row.getString("currency"), defaultPlan ? null : ANNUAL_MONTHS,
                    defaultPlan, json.readValue(row.getString("features"), new TypeReference<List<Object>>() {}),
                    row.getLong("version"), offer.purchasable(), offer.formula(), offer.minCows());
        } catch (JsonProcessingException failure) {
            throw new SQLException("Invalid service plan metadata", failure);
        }
    }

    private FormulaOffer readFormulaOffer(String rawFormula) {
        try {
            var request = json.readValue(rawFormula, Formula.class);
            if (!validator.validate(request).isEmpty()) return null;
            PlanFormula formula = request.toFormula();
            // Use the same minimum herd as formula publication.
            int minCows = formula.freeCows() > 0 ? 1 : formula.stepCows();
            long price = formula.quote(minCows).priceVnd();
            return new FormulaOffer(formula, minCows, price, canPurchase(formula, minCows, price));
        } catch (JsonProcessingException | ArithmeticException invalidFormula) {
            return null;
        }
    }

    private boolean canPurchase(PlanFormula formula, int minCows, long price) {
        if (minCows > MAX_HERD_SIZE) return false;
        if (price > 0) return price <= MAX_TERM_PRICE_VND;
        if (formula.perCowVnd() == 0) return false;
        long firstPaidHerd = (long) formula.freeCows() + formula.stepCows();
        if (firstPaidHerd > MAX_HERD_SIZE) return false;
        try {
            return formula.quote((int) firstPaidHerd).priceVnd() <= MAX_TERM_PRICE_VND;
        } catch (ArithmeticException unsupportedPaidHerd) {
            return false;
        }
    }

    private record FormulaOffer(PlanFormula formula, int minCows, long priceVnd, boolean purchasable) {}
}
