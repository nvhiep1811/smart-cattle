package com.smartcattle.core_service.domain.farm.api;

import java.util.UUID;
import com.smartcattle.core_service.domain.farm.entity.Farm.Status;

/** Owner-only setup/billing access; never admits cattle, workers, uploads, Sync or AI. */
public interface FarmBillingAccess {
    UUID require(UUID farmId);
    UUID lock(UUID farmId);
    /** Entitlement summary: active members, but pending farms are visible only to their Owner. */
    Status requireSubscriptionRead(UUID farmId);
}
