package com.smartcattle.core_service.domain.subscription.gateway;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;

/** Configured merchant boundary for the current VND link-payment workflow, not settlement authority. */
public interface PaymentGateway {
    String channel();
    PaymentLink create(CreateLink request);
    Observation lookup(long orderCode, long expectedAmount);
    VerifiedPaymentEvent recoveredEvidence(Observation observation);
}
