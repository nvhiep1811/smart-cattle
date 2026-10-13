package com.smartcattle.core_service.domain.platform.stats;

import com.smartcattle.core_service.domain.geo.policy.CountryCodePolicy;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PlatformStatsRepository {
    private final JdbcTemplate jdbc;
    private final CountryCodePolicy countries;

    public List<RegionalStatsResponse.Item> regions(String scope, Instant from, Instant to) {
        String sql = "world".equals(scope) ? """
                WITH farm_counts AS (
                    SELECT COALESCE(f.country_code, 'UNKNOWN') AS code,
                           count(*) AS total_farms,
                           count(*) FILTER (WHERE f.created_at >= ? AND f.created_at < ?) AS new_farms
                    FROM farms f
                    GROUP BY COALESCE(f.country_code, 'UNKNOWN')
                ), payment_totals AS (
                    SELECT COALESCE(s.country_code_at_apply, 'UNKNOWN') AS code,
                           sum(s.paid_amount) AS subscription_revenue_vnd
                    FROM subscription_payment_settlements s
                    WHERE s.status = 'APPLIED' AND s.currency = 'VND'
                      AND s.applied_at >= ? AND s.applied_at < ?
                    GROUP BY COALESCE(s.country_code_at_apply, 'UNKNOWN')
                )
                SELECT COALESCE(f.code, p.code) AS code,
                       COALESCE(f.total_farms, 0) AS total_farms,
                       COALESCE(f.new_farms, 0) AS new_farms,
                       COALESCE(p.subscription_revenue_vnd, 0) AS subscription_revenue_vnd
                FROM farm_counts f FULL OUTER JOIN payment_totals p ON p.code = f.code
                ORDER BY code
                """ : """
                WITH farm_counts AS (
                    SELECT COALESCE(f.province_code, 'UNKNOWN') AS code,
                           count(*) AS total_farms,
                           count(*) FILTER (WHERE f.created_at >= ? AND f.created_at < ?) AS new_farms
                    FROM farms f
                    WHERE f.country_code = 'VN'
                    GROUP BY COALESCE(f.province_code, 'UNKNOWN')
                ), payment_totals AS (
                    SELECT COALESCE(s.province_code_at_apply, 'UNKNOWN') AS code,
                           sum(s.paid_amount) AS subscription_revenue_vnd
                    FROM subscription_payment_settlements s
                    WHERE s.status = 'APPLIED' AND s.currency = 'VND'
                      AND s.country_code_at_apply = 'VN'
                      AND s.applied_at >= ? AND s.applied_at < ?
                    GROUP BY COALESCE(s.province_code_at_apply, 'UNKNOWN')
                )
                SELECT COALESCE(f.code, t.code) AS code,
                       COALESCE(p.name, 'Chưa xác định') AS name,
                       COALESCE(f.total_farms, 0) AS total_farms,
                       COALESCE(f.new_farms, 0) AS new_farms,
                       COALESCE(t.subscription_revenue_vnd, 0) AS subscription_revenue_vnd
                FROM farm_counts f FULL OUTER JOIN payment_totals t ON t.code = f.code
                LEFT JOIN provinces p ON p.code = COALESCE(f.code, t.code)
                ORDER BY code
                """;
        return jdbc.query(sql, (rs, row) -> {
                    String code = rs.getString("code");
                    String name = "world".equals(scope)
                            ? ("UNKNOWN".equals(code) ? countries.displayName(null) : countries.displayName(code))
                            : rs.getString("name");
                    return new RegionalStatsResponse.Item(code, name,
                            rs.getLong("total_farms"), rs.getLong("new_farms"),
                            rs.getLong("subscription_revenue_vnd"));
                },
                Timestamp.from(from), Timestamp.from(to), Timestamp.from(from), Timestamp.from(to));
    }
}
