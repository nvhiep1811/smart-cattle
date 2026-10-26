package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;

/** Called only after signature verification or the authenticated provider lookup; not a public verifier. */
public final class PayOsPaymentEvidence {
    private static final long MAX_SAFE_INTEGER = 9007199254740991L;
    private PayOsPaymentEvidence() { }

    public static VerifiedPaymentEvent webhook(PayOsWebhook event) {
        if (event == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return new VerifiedPaymentEvent(event.orderCode(), event.amount(), event.currency(), event.paymentLinkId(),
                event.reference(), event.providerCode(), "00".equals(event.providerCode()),
                event.transactionDateTime(), event.eventHash());
    }

    public static VerifiedPaymentEvent recovered(Observation observation) {
        if (observation == null || !"PAID".equals(observation.status())
                || observation.orderCode() < 1 || observation.orderCode() > MAX_SAFE_INTEGER
                || observation.amount() < 1 || observation.amount() > MAX_SAFE_INTEGER
                || observation.amountPaid() != observation.amount() || observation.amountRemaining() != 0
                || observation.reference() == null || observation.reference().isBlank()
                || observation.paymentLinkId() == null || observation.paymentLinkId().isBlank()) {
            throw new AppException(ErrorCode.CONFLICT, "Provider recovery is not a fully settled payment");
        }
        return webhook(PayOsWebhook.recovered(observation.orderCode(), observation.amount(),
                observation.paymentLinkId(), observation.reference()));
    }
}
