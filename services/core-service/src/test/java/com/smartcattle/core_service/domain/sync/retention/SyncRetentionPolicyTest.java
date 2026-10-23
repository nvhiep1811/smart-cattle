package com.smartcattle.core_service.domain.sync.retention;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import com.smartcattle.core_service.domain.sync.retention.SyncRetentionPolicy.Candidate;
import static org.assertj.core.api.Assertions.assertThat;

class SyncRetentionPolicyTest {
    private final Instant cutoff = Instant.parse("2026-08-01T00:00:00Z");
    private Candidate old(long sequence) { return new Candidate(sequence, cutoff.minusSeconds(1)); }

    @Test void deletesOnlyExpiredPrefix() {
        assertThat(SyncRetentionPolicy.eligibleFloor(4, 9, cutoff,
                List.of(old(5), old(6), new Candidate(7, cutoff.plusSeconds(1)), old(8)))).isEqualTo(6);
    }

    @Test void neverSkipsFreshRowEvenIfLaterTimestampIsOlder() {
        assertThat(SyncRetentionPolicy.eligibleFloor(4, 9, cutoff,
                List.of(new Candidate(5, cutoff.plusSeconds(1)), old(6)))).isEqualTo(4);
    }

    @Test void neverCrossesMissingSequence() {
        assertThat(SyncRetentionPolicy.eligibleFloor(4, 9, cutoff, List.of(old(5), old(7)))).isEqualTo(5);
    }

    @Test void liveSnapshotWatermarkCapsFloor() {
        assertThat(SyncRetentionPolicy.eligibleFloor(4, 5, cutoff, List.of(old(5), old(6)))).isEqualTo(5);
    }

    @Test void exactCutoffIsEligible() {
        assertThat(SyncRetentionPolicy.eligibleFloor(4, 9, cutoff, List.of(new Candidate(5, cutoff)))).isEqualTo(5);
    }

    @Test void emptyRowsNeverInventProgress() {
        assertThat(SyncRetentionPolicy.eligibleFloor(4, 9, cutoff, List.of())).isEqualTo(4);
    }

    @Test void exhaustedLongSequenceDoesNotOverflow() {
        assertThat(SyncRetentionPolicy.eligibleFloor(Long.MAX_VALUE - 1, Long.MAX_VALUE, cutoff,
                List.of(old(Long.MAX_VALUE)))).isEqualTo(Long.MAX_VALUE);
        assertThat(SyncRetentionPolicy.eligibleFloor(Long.MAX_VALUE, Long.MAX_VALUE, cutoff,
                List.of(old(1)))).isEqualTo(Long.MAX_VALUE);
    }
}
