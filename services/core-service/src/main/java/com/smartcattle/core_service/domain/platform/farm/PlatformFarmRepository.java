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
    private static final String COLUMNS = "id, name, address, status, created_at, version";
    private static final String FILTER = " WHERE strpos(lower(name), lower(?)) > 0 AND (? = '' OR status = ?)";
    private static final RowMapper<PlatformFarmView> MAPPER = (rs, row) -> new PlatformFarmView(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("address"),
            rs.getString("status"), rs.getTimestamp("created_at").toInstant(), rs.getLong("version"));

    public List<PlatformFarmView> list(String query, String status, int size, long offset) {
        return jdbc.query("SELECT " + COLUMNS + " FROM farms" + FILTER
                        + " ORDER BY created_at DESC, id ASC LIMIT ? OFFSET ?",
                MAPPER, query, status, status, size, offset);
    }

    public long count(String query, String status) {
        return jdbc.queryForObject("SELECT count(*) FROM farms" + FILTER, Long.class, query, status, status);
    }

    public Optional<PlatformFarmView> find(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM farms WHERE id = ?", MAPPER, id).stream().findFirst();
    }
}
