package com.smartcattle.core_service.domain.cattle.repository;

import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import java.util.List;
import java.util.Optional;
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
    public Optional<String> displayCode(UUID farmId, UUID cattleId) {
        return jdbc.query("SELECT code FROM cattle WHERE farm_id=? AND id=? AND deleted_at IS NULL",
                (row, index) -> row.getString("code"), farmId, cattleId).stream().findFirst();
    }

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

    @Override
    public List<Candidate> exactReadCandidates(UUID farmId, String code) {
        if (farmId == null || code == null || code.isBlank()) {
            return List.of();
        }
        String trimmed = code.trim();
        // Exact case-sensitive match wins; UNIQUE(farm_id, code) is case-sensitive so SC-1 and sc-1 can coexist.
        List<Candidate> exact = jdbc.query("""
                SELECT id,code FROM cattle
                WHERE farm_id=? AND deleted_at IS NULL AND code=?
                LIMIT 2
                """, (row, number) -> new Candidate(row.getObject("id", UUID.class), row.getString("code")),
                farmId, trimmed);
        if (!exact.isEmpty()) {
            return exact;
        }
        // Fallback to case-insensitive equality only when no exact match exists, bounded to 2 rows to detect ambiguity.
        return jdbc.query("""
                SELECT id,code FROM cattle
                WHERE farm_id=? AND deleted_at IS NULL AND lower(btrim(code))=lower(?)
                LIMIT 2
                """, (row, number) -> new Candidate(row.getObject("id", UUID.class), row.getString("code")),
                farmId, trimmed);
    }
}
