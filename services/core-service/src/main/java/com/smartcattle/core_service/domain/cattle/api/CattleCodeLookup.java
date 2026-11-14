package com.smartcattle.core_service.domain.cattle.api;

import java.util.List;
import java.util.UUID;

/** Farm-local active, nondeleted identity candidates; callers still validate exact textual evidence. */
public interface CattleCodeLookup {
    /** Returns at most 1001 candidates, allowing consumers to fail closed above their 1000-candidate bound. */
    List<Candidate> candidates(UUID farmId, String evidence);

    record Candidate(UUID id, String code) { }
}
