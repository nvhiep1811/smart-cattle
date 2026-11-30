package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.config.properties.PayOsReconciliationProperties;
import com.smartcattle.core_service.domain.subscription.repository.PaymentDispatchRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeCheckoutService;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import java.net.URI;
import java.text.Normalizer;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PaymentDispatchService {
    private final FarmBillingAccess access;
    private final SubscriptionOrderRepository orders;
    private final PaymentDispatchRepository dispatches;
    private final PayOsReconciliationProperties reconciliationProperties;
    private final UpgradeCheckoutService upgrades;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket begin(UUID farm, UUID order, String channel, URI cancelUrl, URI returnUrl) {
        access.lock(farm);
        if (channel == null || !channel.matches("[A-Za-z0-9._:-]{1,128}") || !callback(cancelUrl) || !callback(returnUrl)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        var current = orders.find(farm, order, Instant.now()).orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_ORDER_NOT_FOUND));
        if ("PAYMENT_RESOLVED".equals(current.status())
                || (current.operation() == Operation.UPGRADE && orders.hasPaymentResolution(farm, order))) {
            throw new AppException(ErrorCode.CONFLICT, "This payment is already in the resolution process");
        }
        Ticket prior = dispatches.read(farm, order);
        if (prior.token() != null) {
            if (!channel.equals(prior.channel())) throw new AppException(ErrorCode.CONFLICT, "Order belongs to a different payment channel");
            return prior;
        }
        if (!"PREPARED".equals(current.status())) throw new AppException(ErrorCode.CONFLICT, "Local order expired");
        orders.requireExplicitPolicyForDispatch(farm, order);
        long amount;
        try { amount = current.operation()==Operation.UPGRADE ? upgrades.requireDispatchAmount(current) : current.offer().price().longValueExact(); }
        catch (ArithmeticException invalid) { throw new AppException(ErrorCode.INVALID_INPUT); }
        if (amount <= 0 || amount > 9007199254740991L || !"VND".equals(current.offer().currency())
                || current.expiresAt().getEpochSecond() > Integer.MAX_VALUE) throw new AppException(ErrorCode.INVALID_INPUT);
        long orderCode = dispatches.nextCode();
        String description = formatDescription(current.operation(), current.offer().name(), orderCode);
        var request = new CreateLink(orderCode, amount, description, cancelUrl, returnUrl, current.expiresAt());
        UUID token = UUID.randomUUID();
        dispatches.begin(farm, order, token, channel, request);
        return new Ticket(farm, order, token, channel, true, "CREATING", request, null, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket complete(Ticket ticket, PaymentLink link) {
        Ticket stored = lockTicket(ticket);
        if (link == null || link.orderCode() != stored.request().orderCode() || link.amount() != stored.request().amount()) {
            throw new AppException(ErrorCode.CONFLICT, "Payment response does not match dispatch");
        }
        if ("PENDING".equals(stored.status())) {
            if (!link.equals(stored.link())) throw new AppException(ErrorCode.CONFLICT);
            return stored;
        }
        dispatches.finish(stored, link);
        return dispatches.read(ticket.farmId(), ticket.orderId());
    }

    /** A lost create response, replaced by the link a verified lookup found for the same provider order. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket recoverLink(Ticket ticket, PaymentLink link) {
        Ticket stored = lockTicket(ticket);
        if (!"RECONCILIATION_REQUIRED".equals(stored.status())) return stored;
        if (link.orderCode() != stored.request().orderCode() || link.amount() != stored.request().amount()
                || stored.observation() == null || !link.paymentLinkId().equals(stored.observation().paymentLinkId())) {
            throw new AppException(ErrorCode.CONFLICT, "Recovered link does not match dispatch");
        }
        dispatches.finish(stored, link);
        return dispatches.read(ticket.farmId(), ticket.orderId());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket beginReconciliation(UUID farm, UUID order) {
        access.lock(farm);
        orders.find(farm, order, Instant.now())
                .orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_ORDER_NOT_FOUND));
        Ticket stored = dispatches.read(farm, order);
        if (stored.token() == null || stored.request() == null
                || !Set.of("CREATING", "PENDING", "RECONCILIATION_REQUIRED").contains(stored.status())) {
            throw new AppException(ErrorCode.CONFLICT, "Order has no active provider identity to reconcile");
        }
        if (!dispatches.claimReconciliation(stored, reconciliationProperties.minInterval())) {
            throw new AppException(ErrorCode.TOO_MANY_REQUESTS, "Payment reconciliation is cooling down");
        }
        return stored;
    }

    /**
     * Owner-scoped start of a cancellation. A never-dispatched order ends here and null is returned; so does one already
     * ended. A live provider link returns its ticket for the provider cancel and the verified lookup that follows. A
     * link still being created or reconciled, or any payment already received, cannot be cancelled.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket beginCancellation(UUID farm, UUID order) {
        access.lock(farm);
        var current = orders.find(farm, order, Instant.now())
                .orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_ORDER_NOT_FOUND));
        Ticket stored = dispatches.read(farm, order);
        if (stored.token() == null) {
            if ("PREPARED".equals(current.status())) orders.expireUnsent(farm, order);
            return null;
        }
        if (orders.hasSettlement(order)) throw new AppException(ErrorCode.CONFLICT, "Payment already received");
        if (current.checkoutResolvedAt() != null) return null;
        if (!"PENDING".equals(stored.status()) || stored.link() == null) {
            throw new AppException(ErrorCode.CONFLICT, "Payment link is still being created or reconciled");
        }
        return stored;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket recordObservation(Ticket ticket, Observation observation) {
        Ticket stored = lockTicket(ticket);
        validateObservation(stored, observation);
        if (stored.link() != null && !stored.link().paymentLinkId().equals(observation.paymentLinkId())) {
            throw new AppException(ErrorCode.CONFLICT, "Provider link identity does not match dispatch");
        }
        dispatches.recordObservation(stored, observation);
        upgrades.releaseResolved(ticket.farmId(), ticket.orderId());
        return dispatches.read(ticket.farmId(), ticket.orderId());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket recordUnknownObservation(Ticket ticket) {
        Ticket stored = lockTicket(ticket);
        dispatches.recordReconciliationAttempt(stored);
        return dispatches.read(ticket.farmId(), ticket.orderId());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket uncertain(Ticket ticket) {
        Ticket stored = lockTicket(ticket);
        if (!"PENDING".equals(stored.status())) dispatches.finish(stored, null);
        return dispatches.read(ticket.farmId(), ticket.orderId());
    }

    private Ticket lockTicket(Ticket ticket) {
        // Trusted internal completion: persist evidence even if owner access was revoked during HTTP.
        orders.lockFarm(ticket.farmId());
        var stored = dispatches.read(ticket.farmId(), ticket.orderId());
        if (ticket.token() == null || !Objects.equals(ticket.token(), stored.token())
                || !Objects.equals(ticket.channel(), stored.channel())) throw new AppException(ErrorCode.CONFLICT);
        return stored;
    }

    private boolean callback(URI uri) {
        return uri != null && "https".equals(uri.getScheme()) && uri.getHost() != null
                && uri.getUserInfo() == null && uri.getFragment() == null && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    /** Builds a clean, never-truncated ASCII bank transfer description within PayOS's 25-char limit. */
    static String formatDescription(Operation operation, String planName, long orderCode) {
        final int maxLen = 25;
        String code = Long.toString(orderCode);
        String planToken = asciiToken(planName);
        String preferred = switch (operation) {
            case PURCHASE -> {
                String withPlan = planToken.isEmpty()
                        ? "SmartCattle Goi " + code
                        : "SmartCattle Goi " + planToken + " " + code;
                yield withPlan.length() <= maxLen ? withPlan : "SmartCattle Goi " + code;
            }
            case RENEW -> "SmartCattle Gia han " + code;
            case CHANGE -> "SmartCattle Doi goi " + code;
            case UPGRADE -> "SmartCattle Nang cap " + code;
        };
        if (preferred.length() <= maxLen) return preferred;
        String compact = "SmartCattle " + code;
        return compact.length() <= maxLen ? compact : "SmartCattle";
    }

    private static String asciiToken(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .replaceAll("[^A-Za-z0-9 ]+", " ")
                .trim()
                .replaceAll("\\s+", " ");
        return normalized;
    }

    private void validateObservation(Ticket stored, Observation observation) {
        if (observation == null || observation.orderCode() != stored.request().orderCode()
                || observation.amount() != stored.request().amount() || observation.paymentLinkId() == null
                || observation.paymentLinkId().isBlank()
                || !Set.of("PENDING", "PROCESSING", "UNDERPAID", "PAID", "CANCELLED", "EXPIRED", "FAILED")
                .contains(observation.status()) || observation.amountPaid() < 0 || observation.amountRemaining() < 0) {
            throw new AppException(ErrorCode.CONFLICT, "Provider observation does not match dispatch");
        }
    }
}
