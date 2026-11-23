package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import java.util.List;
import java.util.Objects;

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
        var identity = webhook(PayOsWebhook.recovered(observation.orderCode(), observation.amount(),
                observation.paymentLinkId(), observation.reference()));
        // Only the single matching authenticated transfer may supply time. Neither a link aggregate,
        // recovery time nor the server clock is evidence of when the customer paid.
        String rawTime = null;
        if (observation.transfers().size() == 1) {
            var transfer = observation.transfers().getFirst();
            if (transfer.amount() == observation.amount() && Objects.equals(transfer.reference(), observation.reference())) {
                rawTime = transfer.transactionDateTime();
                if (rawTime != null && rawTime.length() > 64) throw new AppException(ErrorCode.CONFLICT);
            }
        }
        return new VerifiedPaymentEvent(identity.orderCode(), identity.amount(), identity.currency(), identity.paymentLinkId(),
                identity.reference(), identity.providerCode(), identity.success(), rawTime, identity.eventHash());
    }

    /** Never substitutes amountPaid for the amount of an individual signed transaction. */
    public static List<VerifiedPaymentEvent> recoveredTransfers(Observation observation) {
        if (observation == null || !"PAID".equals(observation.status()) || observation.transfers().isEmpty()) return List.of();
        if (observation.orderCode() < 1 || observation.orderCode() > MAX_SAFE_INTEGER
                || observation.amount() < 1 || observation.amount() > MAX_SAFE_INTEGER
                || observation.paymentLinkId() == null || observation.paymentLinkId().isBlank()
                || observation.paymentLinkId().length() > 128) throw new AppException(ErrorCode.CONFLICT);
        return observation.transfers().stream().map(transfer -> {
            if (transfer.amount() < 1 || transfer.amount() > MAX_SAFE_INTEGER || transfer.reference() == null
                    || transfer.reference().isBlank() || transfer.reference().length() > 128
                    || (transfer.transactionDateTime() != null && transfer.transactionDateTime().length() > 64)) {
                throw new AppException(ErrorCode.CONFLICT, "Lookup transfer has no admissible individual identity");
            }
            var identity = PayOsWebhook.recovered(observation.orderCode(), transfer.amount(), observation.paymentLinkId(), transfer.reference());
            return new VerifiedPaymentEvent(identity.orderCode(), identity.amount(), identity.currency(), identity.paymentLinkId(),
                    identity.reference(), identity.providerCode(), identity.success(), transfer.transactionDateTime(), identity.eventHash());
        }).toList();
    }
}
