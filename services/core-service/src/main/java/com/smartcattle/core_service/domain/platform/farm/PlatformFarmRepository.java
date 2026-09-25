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
            + "f.province_code, p.name AS province_name, f.country_code";
    private static final String LOCATION_JOIN = " FROM farms f LEFT JOIN provinces p ON p.code = f.province_code";
    private static final String FILTER = " WHERE strpos(lower(f.name), lower(?)) > 0 AND (? = '' OR f.status = ?)";
    private static final RowMapper<PlatformFarmView> MAPPER = (rs, row) -> new PlatformFarmView(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("address"),
            rs.getString("status"), rs.getTimestamp("created_at").toInstant(), rs.getLong("version"),
            rs.getString("province_code"), rs.getString("province_name"), rs.getString("country_code"));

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
