package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.domain.farm.api.FarmAssigneeLookup;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Farm-scoped active member labels (no account emails or user IDs). */
@Repository
@RequiredArgsConstructor
public class FarmAssigneeLookupRepository implements FarmAssigneeLookup {
    private final JdbcTemplate jdbc;

    @Override
    public Optional<String> displayActiveAssignee(UUID farmId, UUID membershipId) {
        return jdbc.query("""
                SELECT coalesce(nullif(btrim(m.farm_display_name), ''),
                                nullif(btrim(u.display_name), '')) AS label
                FROM farm_memberships m
                JOIN users u ON u.id = m.user_id
                WHERE m.farm_id=? AND m.id=? AND m.status='ACTIVE'
                  AND m.farm_role IN ('FARM_OWNER', 'FIELD_WORKER')
                  AND u.enabled=true AND u.platform_role IS NULL
                """, (row, index) -> row.getString("label"), farmId, membershipId).stream()
                .filter(label -> label != null && !label.isBlank() && !label.contains("@")).findFirst();
    }

    @Override
    public List<Candidate> matchingActiveAssignees(UUID farmId, String evidence) {
        if (farmId == null || evidence == null || evidence.isBlank()) {
            return List.of();
        }
        List<Candidate> rows = jdbc.query("""
                SELECT m.id AS membership_id,
                       coalesce(nullif(btrim(m.farm_display_name), ''),
                                nullif(btrim(u.display_name), '')) AS label
                FROM farm_memberships m
                JOIN users u ON u.id = m.user_id
                LEFT JOIN farm_worker_profiles p ON p.membership_id = m.id
                WHERE m.farm_id=? AND m.status='ACTIVE'
                  AND m.farm_role IN ('FARM_OWNER', 'FIELD_WORKER')
                  AND u.enabled=true AND u.platform_role IS NULL
                  AND (
                    (coalesce(nullif(btrim(m.farm_display_name), ''), nullif(btrim(u.display_name), '')) IS NOT NULL
                     AND length(coalesce(nullif(btrim(m.farm_display_name), ''), nullif(btrim(u.display_name), ''))) >= 2
                     AND position(fold_vi(coalesce(nullif(btrim(m.farm_display_name), ''), nullif(btrim(u.display_name), ''))) in fold_vi(?)) > 0)
                    OR (p.employee_code IS NOT NULL AND length(btrim(p.employee_code)) >= 2
                        AND position(fold_vi(btrim(p.employee_code)) in fold_vi(?)) > 0)
                  )
                ORDER BY m.created_at, m.id
                LIMIT 51
                """, (row, number) -> new Candidate(row.getObject("membership_id", UUID.class), row.getString("label")),
                farmId, evidence, evidence);
        return rows.stream()
                .filter(c -> c.label() != null && !c.label().isBlank() && !c.label().contains("@"))
                .toList();
    }
}
