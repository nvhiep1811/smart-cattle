package com.smartcattle.core_service.domain.subscription.api;

import java.util.UUID;

/** Operator authorization for paid-upgrade resolution, evaluated after obtaining the farm lock. */
public interface PaymentResolutionOperatorAuthority {
    UUID lockCurrentOperator();
}
