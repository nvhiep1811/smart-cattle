package com.smartcattle.core_service.domain.sync.ack;

/** Closed business trigger vocabulary recorded when a field device acknowledges a sync cursor. */
public enum SyncEventKind {
    INITIAL_SYNC,
    APP_OPEN,
    ONLINE_RECOVERY,
    OUTBOX_FLUSH,
    MANUAL_REFRESH
}
