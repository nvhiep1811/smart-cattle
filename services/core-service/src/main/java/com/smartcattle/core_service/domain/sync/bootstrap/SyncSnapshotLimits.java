package com.smartcattle.core_service.domain.sync.bootstrap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public record SyncSnapshotLimits(int maxItems, long maxBytes) {
    public SyncSnapshotLimits(@Value("${app.sync.bootstrap.max-items:100000}") int maxItems,
            @Value("${app.sync.bootstrap.max-bytes:67108864}") long maxBytes) {
        if (maxItems < 1 || maxItems > 100000 || maxBytes < 1 || maxBytes > 67108864) {
            throw new IllegalArgumentException("Bootstrap limits must be within 100000 items and 67108864 bytes");
        }
        this.maxItems = maxItems; this.maxBytes = maxBytes;
    }
}
