package com.smartcattle.core_service.domain.farm.spi;

import java.util.UUID;

/**
 * Offboarding asks the lot module about the lots a leaving worker keeps (bàn giao lô #39). Runs inside Farm's
 * offboarding transaction; the lot module owns the handover itself.
 */
public interface WorkerLotHandover {
    /** Whether the worker keeps a running lot from today on. */
    boolean keepsLot(UUID farm, UUID member);

    /** Each lot the worker keeps passes to who takes their work (one worker, one lot still holds). */
    void handOver(UUID farm, UUID from, UUID to);
}
