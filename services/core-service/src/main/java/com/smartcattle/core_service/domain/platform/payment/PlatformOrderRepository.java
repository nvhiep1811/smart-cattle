package com.smartcattle.core_service.domain.platform.payment;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PlatformOrderRepository {
    private final JdbcTemplate jdbc;

    public List<PlatformOrderView> list(int size, long offset) {
        return jdbc.query("""
                SELECT o.id, o.provider_order_code, o.farm_id, f.name AS farm_name, o.offer->>'name' AS plan_name,
                       o.operation, coalesce(o.payable_vnd, round((o.offer->>'price')::numeric))::bigint AS amount,
                       CASE WHEN o.settlement_applied_at IS NOT NULL OR o.status = 'CREDIT_APPLIED' THEN 'APPLIED'
                            ELSE o.status END AS state,
                       o.created_at, o.settlement_applied_at
                FROM subscription_orders o JOIN farms f ON f.id = o.farm_id
                ORDER BY o.created_at DESC, o.id ASC
                LIMIT ? OFFSET ?
                """, (rs, row) -> new PlatformOrderView(rs.getObject("id", UUID.class),
                rs.getObject("provider_order_code") == null ? null : rs.getLong("provider_order_code"),
                rs.getObject("farm_id", UUID.class), rs.getString("farm_name"), rs.getString("plan_name"),
                rs.getString("operation"), rs.getLong("amount"), rs.getString("state"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("settlement_applied_at") == null ? null
                        : rs.getTimestamp("settlement_applied_at").toInstant()), size, offset);
    }

    public long count() {
        return jdbc.queryForObject("SELECT count(*) FROM subscription_orders", Long.class);
    }
}
