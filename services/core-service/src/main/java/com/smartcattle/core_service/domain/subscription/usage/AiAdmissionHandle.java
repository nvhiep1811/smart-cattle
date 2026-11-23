package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiPeriod;
import java.time.Instant;
import java.util.UUID;

/** Server-issued proof. No public constructor and never an HTTP/provider input. */
public final class AiAdmissionHandle {
    private final UUID operationId;
    private final UUID farmId;
    private final UUID actorId;
    private final AiMeter meter;
    private final AiPeriod period;
    private final UUID fence;
    private final Instant deadline;

    AiAdmissionHandle(UUID operationId, UUID farmId, UUID actorId, AiMeter meter,
            AiPeriod period, UUID fence, Instant deadline) {
        this.operationId = operationId; this.farmId = farmId; this.actorId = actorId;
        this.meter = meter; this.period = period; this.fence = fence; this.deadline = deadline;
    }
    public UUID operationId() { return operationId; }
    public UUID farmId() { return farmId; }
    public UUID actorId() { return actorId; }
    public AiMeter meter() { return meter; }
    public AiPeriod period() { return period; }
    UUID fence() { return fence; }
    public Instant deadline() { return deadline; }
}
