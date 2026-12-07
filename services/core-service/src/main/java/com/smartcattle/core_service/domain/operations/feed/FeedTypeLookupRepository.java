package com.smartcattle.core_service.domain.operations.feed;

import com.smartcattle.core_service.domain.operations.api.FeedTypeLookup;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class FeedTypeLookupRepository implements FeedTypeLookup {
    private final JdbcTemplate jdbc;

    @Override
    public Optional<Display> display(UUID farmId, UUID id) {
        return jdbc.query("SELECT name, unit FROM feed_types WHERE farm_id=? AND id=?",
                (row, number) -> new Display(row.getString("name"), row.getString("unit")),
                farmId, id).stream().findFirst();
    }

    @Override
    public List<Candidate> matchingActiveFeedTypes(UUID farmId, String evidence) {
        if (farmId == null || evidence == null || evidence.isBlank()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT id, name, unit FROM feed_types
                WHERE farm_id=? AND status='ACTIVE'
                  AND (position(id::text in lower(?)) > 0
                    OR (length(btrim(name)) >= 2 AND position(fold_vi(btrim(name)) in fold_vi(?)) > 0))
                ORDER BY length(btrim(name)) DESC, id
                LIMIT 51
                """, (row, number) -> new Candidate(row.getObject("id", UUID.class), row.getString("name"),
                        row.getString("unit")), farmId, evidence, evidence);
    }
}
