package com.smartcattle.core_service.domain.sync.retention;

import java.time.Instant;
import java.util.List;

final class SyncRetentionPolicy {
    private SyncRetentionPolicy() {}

    record Candidate(long sequence, Instant changedAt) {}

    static long eligibleFloor(long floor, long upperBound, Instant cutoff, List<Candidate> rows) {
        long eligible = floor;
        for (Candidate row : rows) {
            // Test the upper bound before adding one: the counter can reach Long.MAX_VALUE.
            if (eligible >= upperBound || row.sequence() != eligible + 1
                    || row.changedAt().isAfter(cutoff)) break;
            eligible = row.sequence();
        }
        return eligible;
    }
}
