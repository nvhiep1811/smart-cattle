package com.smartcattle.core_service.testsupport.catalog;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Historical lot fixtures for tests that exercise operations after a lot already exists. */
public final class LotFixtures {
    private LotFixtures() {}

    public static UUID existingLot(JdbcTemplate jdbc, UUID farm, String name, String start) {
        return existingLot(jdbc, farm, name, LocalDate.parse(start), null, null);
    }

    public static UUID existingLot(JdbcTemplate jdbc, UUID farm, String name, LocalDate start,
            LocalDate expectedEnd, UUID barn) {
        UUID lot = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO production_batches(id,farm_id,name,start_date,expected_end_date,status,barn_id)
                VALUES (?,?,?,?,?,'ACTIVE',?)
                """, lot, farm, name, start, expectedEnd, barn);
        return lot;
    }
}
