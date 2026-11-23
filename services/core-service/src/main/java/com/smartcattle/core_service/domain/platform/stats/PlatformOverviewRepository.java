package com.smartcattle.core_service.domain.platform.stats;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PlatformOverviewRepository {
    /** Months are counted on the Vietnam calendar, where the platform's farms and money live. */
    static final String ZONE = "Asia/Ho_Chi_Minh";
    private final JdbcTemplate jdbc;

    /** Single-row counts over farms, accounts, subscriptions and orders; the window only bounds the "new" counts. */
    public Map<String, Long> counts(Instant from, Instant to) {
        return jdbc.queryForObject("""
                SELECT
                  (SELECT count(*) FROM farms) AS total_farms,
                  (SELECT count(*) FROM farms WHERE created_at >= ? AND created_at < ?) AS new_farms,
                  (SELECT count(*) FROM farms WHERE status = 'ACTIVE') AS active_farms,
                  (SELECT count(*) FROM farms WHERE status = 'SUSPENDED') AS suspended_farms,
                  (SELECT count(*) FROM users) AS total_accounts,
                  (SELECT count(*) FROM users WHERE created_at >= ? AND created_at < ?) AS new_accounts,
                  (SELECT count(DISTINCT user_id) FROM farm_memberships
                     WHERE status = 'ACTIVE' AND farm_role = 'FARM_OWNER') AS owner_accounts,
                  (SELECT count(DISTINCT user_id) FROM farm_memberships
                     WHERE status = 'ACTIVE' AND farm_role = 'FIELD_WORKER') AS worker_accounts,
                  (SELECT count(*) FROM users WHERE NOT enabled) AS disabled_accounts,
                  (SELECT count(DISTINCT s.farm_id) FROM farm_subscriptions s JOIN service_plans p ON p.id = s.service_plan_id
                     WHERE s.status = 'ACTIVE' AND p.price > 0 AND (s.expires_at IS NULL OR s.expires_at > now())) AS paying_farms,
                  (SELECT coalesce(round(sum(p.price / greatest(p.billing_period_months, 1))), 0)
                     FROM farm_subscriptions s JOIN service_plans p ON p.id = s.service_plan_id
                     WHERE s.status = 'ACTIVE' AND p.price > 0 AND (s.expires_at IS NULL OR s.expires_at > now())) AS mrr_vnd,
                  (SELECT count(*) FROM subscription_orders
                     WHERE status IN ('CREATING', 'PENDING') AND settlement_applied_at IS NULL) AS pending_orders,
                  (SELECT count(*) FROM subscription_orders WHERE status = 'RECONCILIATION_REQUIRED') AS reconciliation_orders
                """, (rs, row) -> {
                    Map<String, Long> out = new HashMap<>();
                    for (String c : List.of("total_farms", "new_farms", "active_farms", "suspended_farms",
                            "total_accounts", "new_accounts", "owner_accounts", "worker_accounts", "disabled_accounts",
                            "paying_farms", "mrr_vnd", "pending_orders", "reconciliation_orders")) {
                        out.put(c, rs.getLong(c));
                    }
                    return out;
                }, Timestamp.from(from), Timestamp.from(to), Timestamp.from(from), Timestamp.from(to));
    }

    /** Applied subscription money by Vietnam month (yyyy-MM) in [from, to); months without money are absent. */
    public Map<String, Long> revenueByMonth(Instant from, Instant to) {
        Map<String, Long> out = new HashMap<>();
        jdbc.query("""
                SELECT to_char(s.applied_at AT TIME ZONE '%s', 'YYYY-MM') AS month, sum(s.paid_amount) AS amount
                FROM subscription_payment_settlements s
                WHERE s.status = 'APPLIED' AND s.currency = 'VND' AND s.applied_at >= ? AND s.applied_at < ?
                GROUP BY 1
                """.formatted(ZONE), rs -> { out.put(rs.getString("month"), rs.getLong("amount")); },
                Timestamp.from(from), Timestamp.from(to));
        return out;
    }

    public List<PlatformOverviewView.Plan> farmsByPlan() {
        return jdbc.query("""
                SELECT p.code, p.name, p.price > 0 AS paid, count(DISTINCT s.farm_id) AS farms
                FROM farm_subscriptions s JOIN service_plans p ON p.id = s.service_plan_id
                WHERE s.status = 'ACTIVE' AND (s.expires_at IS NULL OR s.expires_at > now())
                GROUP BY p.code, p.name, p.price
                ORDER BY farms DESC, p.code ASC
                """, (rs, row) -> new PlatformOverviewView.Plan(rs.getString("code"), rs.getString("name"),
                rs.getBoolean("paid"), rs.getLong("farms")));
    }
}
