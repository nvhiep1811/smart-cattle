package com.smartcattle.core_service.domain.farm.api;

import com.smartcattle.core_service.domain.farm.entity.Farm.Status;
import java.util.UUID;

/** Internal collaborator for already-verified settlement, joining its atomic transaction. */
public interface FarmPaidActivation {
    Status lock(UUID farmId);
    void activatePending(UUID farmId);
}
