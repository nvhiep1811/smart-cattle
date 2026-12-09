package com.smartcattle.core_service.domain.subscription.pricing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OwnerPlanCatalog {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public record Plan(UUID id, String name, PlanFormula formula) {}

    Optional<Plan> published(UUID id) {
        return jdbc.query("""
                SELECT id,name,formula FROM service_plans
                WHERE id=? AND status='ACTIVE' AND currency='VND' AND formula IS NOT NULL
                """, this::map, id).stream().findFirst();
    }

    public Optional<Plan> defaultPlan() {
        return jdbc.query("""
                SELECT id,name,formula FROM service_plans
                WHERE is_default AND status='ACTIVE' AND price=0 AND formula IS NOT NULL
                """, this::map).stream().findFirst();
    }

    public String name(UUID id) {
        return jdbc.queryForObject("SELECT name FROM service_plans WHERE id=?", String.class, id);
    }

    private Plan map(ResultSet row, int index) throws SQLException {
        try {
            return new Plan(row.getObject("id", UUID.class), row.getString("name"),
                    json.readValue(row.getString("formula"), PlanFormula.class));
        } catch (JsonProcessingException failure) {
            throw new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
        }
    }
}
