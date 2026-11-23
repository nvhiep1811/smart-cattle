package com.smartcattle.core_service.domain.sync.retention;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class SyncRetentionSchedulerTest {
    @Test void oneBatchPerTickContinuesPastFailureAndWrapsAtEnd() {
        UUID first = new UUID(0, 1), second = new UUID(0, 2), third = new UUID(0, 3);
        List<UUID> visited = new ArrayList<>();
        List<UUID> boundaries = new ArrayList<>();
        var repository = new SyncRetentionRepository(null) {
            @Override public List<UUID> farmsAfter(UUID after) {
                boundaries.add(after);
                if (after == null) return List.of(first, second);
                if (after.equals(second)) return List.of(third);
                return List.of();
            }
        };
        var service = new SyncRetentionService(null, null) {
            @Override public CleanupResult cleanFarm(UUID farm) {
                visited.add(farm);
                if (farm.equals(first)) throw new IllegalStateException("Simulated per-farm failure");
                return new CleanupResult(true, 0, 0, 0);
            }
        };
        var scheduler = new SyncRetentionScheduler(repository, service);
        scheduler.scan();
        assertThat(visited).containsExactly(first, second);
        scheduler.scan();
        assertThat(visited).containsExactly(first, second, third);
        scheduler.scan();
        assertThat(visited).containsExactly(first, second, third);
        scheduler.scan();
        assertThat(visited).containsExactly(first, second, third, first, second);
        assertThat(boundaries).containsExactly(null, second, third, null);
    }
}
