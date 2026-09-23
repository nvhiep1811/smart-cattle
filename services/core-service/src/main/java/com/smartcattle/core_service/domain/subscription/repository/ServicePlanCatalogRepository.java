package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ServicePlanCatalogRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public List<ServicePlanDto> findPublished() {
        return jdbc.query("""
                SELECT id, code, name, price, currency, billing_period_months,
                       is_default, features, limits, version
                FROM service_plans
                WHERE status = 'ACTIVE' AND currency = 'VND' AND price = trunc(price)
                  AND ((is_default AND price = 0 AND billing_period_months IS NULL)
                    OR (NOT is_default AND price > 0 AND billing_period_months > 0))
                ORDER BY is_default DESC, code ASC
                """, (rs, row) -> {
                    try {
                        return new ServicePlanDto(rs.getObject("id", UUID.class), rs.getString("code"),
                                rs.getString("name"), rs.getBigDecimal("price"), rs.getString("currency"),
                                rs.getObject("billing_period_months", Integer.class), rs.getBoolean("is_default"),
                                json.readValue(rs.getString("features"), new TypeReference<List<Object>>() {}),
                                json.readValue(rs.getString("limits"), new TypeReference<Map<String, Object>>() {}), rs.getLong("version"));
                    } catch (JsonProcessingException exception) {
                        throw new SQLException("Invalid service plan metadata", exception);
                    }
                });
    }
}
