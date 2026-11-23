package com.smartcattle.core_service.domain.farm.spi;

import java.util.UUID;

/** Subscription owner enrolls the new farm in the caller's existing transaction. */
public interface FarmSubscriptionEnrollment {
    void enroll(UUID farmId);
}
