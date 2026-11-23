package com.smartcattle.core_service.domain.farm.api;

import java.util.List;
import java.util.UUID;

/**
 * Owner-only active farm membership label candidates.
 * Implementations MUST NEVER return account emails or raw user IDs, and callers MUST NOT expose
 * assignee directories to Workers.
 */
public interface FarmAssigneeLookup {
    List<Candidate> matchingActiveAssignees(UUID farmId, String evidence);

    record Candidate(UUID membershipId, String label) { }
}
