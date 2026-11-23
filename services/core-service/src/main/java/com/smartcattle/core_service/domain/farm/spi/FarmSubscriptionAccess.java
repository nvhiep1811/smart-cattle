package com.smartcattle.core_service.domain.farm.spi;

import java.time.Instant;
import java.util.UUID;

/** Subscription-owned lifecycle assessment; callers retain current tenant authorization. */
public interface FarmSubscriptionAccess {
    enum State { FREE, PAID, READ_ONLY, PENDING_PAYMENT, UNAVAILABLE }
    State resolve(UUID farmId, Instant at);
    /** Caller holds the farm lock and has authorized the current actor; no quota-mode bypass. */
    void requireWriteAdmission(UUID farmId);
    /** Assessment for trusted background jobs: expected restrictions skip work, configuration failures still propagate. */
    boolean permitsNewBusiness(UUID farmId);
}
