package com.smartcattle.core_service.domain.operations.feed;

import com.smartcattle.core_service.domain.operations.api.FeedTypeLookup;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class FeedTypeLookupRepository implements FeedTypeLookup {
    private final JdbcTemplate jdbc;

    @Override
    public List<Candidate> matchingActiveFeedTypes(UUID farmId, String evidence) {
        if (farmId == null || evidence == null || evidence.isBlank()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT id, name FROM feed_types
                WHERE farm_id=? AND status='ACTIVE'
                  AND length(btrim(name)) >= 2
                  AND position(lower(btrim(name)) in lower(?)) > 0
                ORDER BY length(btrim(name)) DESC, id
                LIMIT 51
                """, (row, number) -> new Candidate(row.getObject("id", UUID.class), row.getString("name")),
                farmId, evidence);
    }
}
