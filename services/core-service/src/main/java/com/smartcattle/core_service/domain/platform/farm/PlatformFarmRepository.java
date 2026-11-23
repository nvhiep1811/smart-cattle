package com.smartcattle.core_service.domain.platform.farm;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PlatformFarmRepository {
    private final JdbcTemplate jdbc;
    private static final String COLUMNS = "f.id, f.name, f.address, f.status, f.created_at, f.version, "
            + "f.province_code, p.name AS province_name, f.country_code, "
            + "o.id AS owner_id, coalesce(o.display_name, o.username) AS owner_name, o.email AS owner_email, "
            + "(SELECT count(*) FROM farm_memberships m WHERE m.farm_id = f.id AND m.status = 'ACTIVE') AS member_count, "
            + "sp.name AS plan_name, coalesce(sp.price, 0) > 0 AS plan_paid";
    private static final String LOCATION_JOIN = " FROM farms f LEFT JOIN provinces p ON p.code = f.province_code"
            + " LEFT JOIN LATERAL (SELECT u.id, u.display_name, u.username, u.email FROM farm_memberships m"
            + " JOIN users u ON u.id = m.user_id WHERE m.farm_id = f.id AND m.farm_role = 'FARM_OWNER'"
            + " AND m.status = 'ACTIVE' ORDER BY m.created_at ASC LIMIT 1) o ON TRUE"
            + " LEFT JOIN LATERAL (SELECT s.service_plan_id FROM farm_subscriptions s WHERE s.farm_id = f.id"
            + " AND s.status = 'ACTIVE' ORDER BY s.started_at DESC LIMIT 1) fs ON TRUE"
            + " LEFT JOIN service_plans sp ON sp.id = fs.service_plan_id";
    private static final String FILTER = " WHERE strpos(lower(f.name), lower(?)) > 0 AND (? = '' OR f.status = ?)";
    private static final RowMapper<PlatformFarmView> MAPPER = (rs, row) -> new PlatformFarmView(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("address"),
            rs.getString("status"), rs.getTimestamp("created_at").toInstant(), rs.getLong("version"),
            rs.getString("province_code"), rs.getString("province_name"), rs.getString("country_code"),
            rs.getObject("owner_id", UUID.class), rs.getString("owner_name"), rs.getString("owner_email"),
            rs.getLong("member_count"), rs.getString("plan_name"), rs.getBoolean("plan_paid"));

    public List<PlatformFarmView> list(String query, String status, int size, long offset) {
        return jdbc.query("SELECT " + COLUMNS + LOCATION_JOIN + FILTER
                        + " ORDER BY f.created_at DESC, f.id ASC LIMIT ? OFFSET ?",
                MAPPER, query, status, status, size, offset);
    }

    public long count(String query, String status) {
        return jdbc.queryForObject("SELECT count(*) FROM farms f" + FILTER, Long.class, query, status, status);
    }

    public Optional<PlatformFarmView> find(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + LOCATION_JOIN + " WHERE f.id = ?", MAPPER, id)
                .stream().findFirst();
    }
}
