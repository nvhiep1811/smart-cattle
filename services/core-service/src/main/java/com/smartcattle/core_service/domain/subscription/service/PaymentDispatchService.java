package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.integration.payment.PayOsClient;
import com.smartcattle.core_service.integration.payment.PayOsQueryClient;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.config.properties.PayOsReconciliationProperties;
import com.smartcattle.core_service.domain.subscription.repository.PaymentDispatchRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import java.net.URI;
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
    private final TenantAccessPolicy access;
    private final SubscriptionOrderRepository orders;
    private final PaymentDispatchRepository dispatches;
    private final PayOsReconciliationProperties reconciliationProperties;
    public record Ticket(UUID farmId, UUID orderId, UUID token, String channel, boolean send,
                         String status, PayOsClient.CreateLink request, PayOsClient.PaymentLink link,
                         PayOsQueryClient.Observation observation) { }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket begin(UUID farm, UUID order, String channel, URI cancelUrl, URI returnUrl) {
        access.require(farm, true);
        if (channel == null || !channel.matches("[A-Za-z0-9._:-]{1,128}") || !callback(cancelUrl) || !callback(returnUrl)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        orders.lockFarm(farm);
        var current = orders.find(farm, order, Instant.now()).orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_ORDER_NOT_FOUND));
        Ticket prior = dispatches.read(farm, order);
        if (prior.token() != null) {
            if (!channel.equals(prior.channel())) throw new AppException(ErrorCode.CONFLICT, "Order belongs to a different payment channel");
            return prior;
        }
        if (!"PREPARED".equals(current.status())) throw new AppException(ErrorCode.CONFLICT, "Local order expired");
        orders.requireExplicitPolicyForDispatch(farm, order);
        long amount;
        try { amount = current.offer().price().longValueExact(); }
        catch (ArithmeticException invalid) { throw new AppException(ErrorCode.INVALID_INPUT); }
        if (amount <= 0 || amount > 9007199254740991L || !"VND".equals(current.offer().currency())
                || current.expiresAt().getEpochSecond() > Integer.MAX_VALUE) throw new AppException(ErrorCode.INVALID_INPUT);
        var request = new PayOsClient.CreateLink(dispatches.nextCode(), amount, "SMARTCATT", cancelUrl, returnUrl, current.expiresAt());
        UUID token = UUID.randomUUID();
        dispatches.begin(farm, order, token, channel, request);
        return new Ticket(farm, order, token, channel, true, "CREATING", request, null, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket complete(Ticket ticket, PayOsClient.PaymentLink link) {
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

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket beginReconciliation(UUID farm, UUID order) {
        access.require(farm, true);
        orders.lockFarm(farm);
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

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Ticket recordObservation(Ticket ticket, PayOsQueryClient.Observation observation) {
        Ticket stored = lockTicket(ticket);
        validateObservation(stored, observation);
        if (stored.link() != null && !stored.link().paymentLinkId().equals(observation.paymentLinkId())) {
            throw new AppException(ErrorCode.CONFLICT, "Provider link identity does not match dispatch");
        }
        dispatches.recordObservation(stored, observation);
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

    private void validateObservation(Ticket stored, PayOsQueryClient.Observation observation) {
        if (observation == null || observation.orderCode() != stored.request().orderCode()
                || observation.amount() != stored.request().amount() || observation.paymentLinkId() == null
                || observation.paymentLinkId().isBlank()
                || !Set.of("PENDING", "PROCESSING", "UNDERPAID", "PAID", "CANCELLED", "EXPIRED", "FAILED")
                .contains(observation.status()) || observation.amountPaid() < 0 || observation.amountRemaining() < 0) {
            throw new AppException(ErrorCode.CONFLICT, "Provider observation does not match dispatch");
        }
    }
}
