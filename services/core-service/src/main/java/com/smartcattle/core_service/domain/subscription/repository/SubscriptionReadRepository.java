package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.domain.subscription.dto.ActiveSubscriptionDto;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SubscriptionReadRepository {
    private final JdbcTemplate jdbc;
    @Value("${app.subscription.renewal.window-days:7}")
    private int renewalWindowDays = 7;

    public Optional<ActiveSubscriptionDto> findActive(UUID farmId, Instant at) {
        // An inactive catalog offer does not revoke an existing subscription.
        return jdbc.query("""
                SELECT s.id, s.farm_id, s.service_plan_id, p.code, p.name, p.is_default,
                       s.started_at, s.expires_at, s.auto_renew,
                       coalesce(s.contracted_price_vnd, p.price) AS contracted_price_vnd,
                       coalesce(s.contracted_billing_period_months, p.billing_period_months) AS contracted_billing_period_months
                FROM farm_subscriptions s
                JOIN service_plans p ON p.id = s.service_plan_id
                WHERE s.farm_id = ? AND s.status = 'ACTIVE'
                  AND s.started_at <= ? AND (s.expires_at IS NULL OR s.expires_at > ?)
                """, (rs, row) -> {
                    Instant startedAt = rs.getTimestamp("started_at").toInstant();
                    Timestamp expiresTs = rs.getTimestamp("expires_at");
                    Instant expiresAt = expiresTs == null ? null : expiresTs.toInstant();
                    boolean defaultPlan = rs.getBoolean("is_default");
                    Instant renewalOpensAt = (!defaultPlan && expiresAt != null)
                            ? (renewalWindowDays < 0 ? startedAt : expiresAt.minus(renewalWindowDays, ChronoUnit.DAYS))
                            : null;
                    BigDecimal contractedPrice = rs.getBigDecimal("contracted_price_vnd");
                    Integer contractedMonths = rs.getObject("contracted_billing_period_months", Integer.class);
                    return new ActiveSubscriptionDto(rs.getObject("id", UUID.class),
                            rs.getObject("farm_id", UUID.class), rs.getObject("service_plan_id", UUID.class),
                            rs.getString("code"), rs.getString("name"), startedAt,
                            expiresAt, rs.getBoolean("auto_renew"),
                            contractedPrice, contractedMonths, renewalOpensAt);
                }, farmId, Timestamp.from(at), Timestamp.from(at)).stream().findFirst();
    }
}
