package com.smartcattle.core_service.domain.cattle.repository;

import com.smartcattle.core_service.domain.cattle.api.CattleStatusLookup;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class CattleStatusLookupRepository implements CattleStatusLookup {
    private final JdbcTemplate jdbc;

    @Override
    public Optional<State> findStatus(UUID farmId, UUID cattleId) {
        return jdbc.query("""
                SELECT c.status FROM cattle c
                JOIN cattle_intake_records i ON i.farm_id=c.farm_id AND i.cattle_id=c.id
                WHERE c.farm_id=? AND c.id=? AND c.deleted_at IS NULL
                """, (row, index) -> "ACTIVE".equals(row.getString("status")) ? State.ACTIVE : State.INACTIVE,
                farmId, cattleId).stream().findFirst();
    }
}
