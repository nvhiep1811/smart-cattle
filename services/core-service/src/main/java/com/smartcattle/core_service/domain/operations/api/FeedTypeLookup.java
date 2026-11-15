package com.smartcattle.core_service.domain.operations.api;

import java.util.List;
import java.util.UUID;

/** Farm-scoped active feed-type name candidates; callers still require textual evidence. */
public interface FeedTypeLookup {
    List<Candidate> matchingActiveFeedTypes(UUID farmId, String evidence);

    record Candidate(UUID id, String name) { }
}
