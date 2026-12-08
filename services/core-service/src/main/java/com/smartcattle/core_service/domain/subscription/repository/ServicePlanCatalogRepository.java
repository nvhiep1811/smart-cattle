package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.dto.CatalogServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.PlanFormulaRequests.Formula;
import com.smartcattle.core_service.domain.subscription.pricing.PlanFormula;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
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

    public List<CatalogServicePlanDto> findPublished() {
        return jdbc.query("""
                SELECT id, code, name, price, currency, is_default, features, version, formula, formula_revision
                FROM service_plans
                WHERE status='ACTIVE' AND currency='VND' AND formula IS NOT NULL AND formula_revision>0
                ORDER BY is_default DESC, code ASC
                """, this::mapPublished).stream().filter(Objects::nonNull).toList();
    }

    private CatalogServicePlanDto mapPublished(ResultSet row, int index) throws SQLException {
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
