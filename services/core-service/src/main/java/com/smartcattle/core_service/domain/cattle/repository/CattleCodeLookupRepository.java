package com.smartcattle.core_service.domain.cattle.repository;

import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Cattle owns the identity/visibility query; Agent owns prompt interpretation. */
@Repository
@RequiredArgsConstructor
public class CattleCodeLookupRepository implements CattleCodeLookup {
    private final JdbcTemplate jdbc;

    @Override
    public List<Candidate> candidates(UUID farmId, String evidence) {
        return jdbc.query("""
                SELECT id,code FROM cattle
                WHERE farm_id=? AND status='ACTIVE' AND deleted_at IS NULL
                  AND position(code in ?) > 0
                LIMIT 1001
                """, (row, number) -> new Candidate(row.getObject("id", UUID.class), row.getString("code")),
                farmId, evidence);
    }
}
