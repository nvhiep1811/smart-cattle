package com.smartcattle.core_service.domain.cattle.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Farm-local active, nondeleted identity candidates; callers still validate exact textual evidence. */
public interface CattleCodeLookup {
    /** Returns at most 1001 candidates, allowing consumers to fail closed above their 1000-candidate bound. */
    List<Candidate> candidates(UUID farmId, String evidence);

    /** A nondeleted code for an already-authorized farm; includes cattle no longer being raised. */
    Optional<String> displayCode(UUID farmId, UUID cattleId);

    /** Read-only resolution: exact case-sensitive match first, else bounded case-insensitive fallback, nondeleted only. */
    default List<Candidate> exactReadCandidates(UUID farmId, String code) {
        return List.of();
    }

    record Candidate(UUID id, String code) { }
}
