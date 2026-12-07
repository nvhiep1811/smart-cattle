package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEmailRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionLifecycleEmailPublisher {
    private final SubscriptionEmailRepository repository;
    private final EmailOutboxService outbox;
    private final EmailProperties properties;
    private final OwnerFreeAllocationRepository allocations;

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancellationScheduled(UUID farmId, UUID cancellationId, Instant effectiveAt) {
        String recipient = owner(farmId);
        if (recipient == null) return;
        enqueue("subscription-cancellation:" + farmId + ":scheduled:" + cancellationId,
                EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED, recipient,
                Map.of("planName", repository.cancellationPlan(farmId,cancellationId), "effectiveAt", effectiveAt.toString(),
                        "nextAccessState", defaultAvailable(farmId) ? "FREE" : "READ_ONLY"), null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancellationResolved(UUID farmId, UUID cancellationId, String status, Instant effectiveAt) {
        String recipient = owner(farmId);
        if (recipient == null) return;
        var variables = new HashMap<>(Map.of("planName", repository.cancellationPlan(farmId,cancellationId), "status", status,
                "changeType", "CANCELLATION", "effectiveAt", effectiveAt.toString()));
        if ("APPLIED".equals(status)) variables.put("nextAccessState", defaultAvailable(farmId) ? "FREE" : "READ_ONLY");
        enqueue("subscription-cancellation:" + farmId + ":resolved:" + cancellationId,
                EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED, recipient, variables, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void changeApplied(UUID farmId, UUID changeId, UUID planId, Instant effectiveAt) {
        String recipient = owner(farmId);
        if (recipient == null) return;
        enqueue("subscription-change:" + changeId + ":applied", EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED,
                recipient, Map.of("planName", planName(planId), "status", "APPLIED",
                        "changeType", "PLAN_CHANGE", "effectiveAt", effectiveAt.toString()), null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void expiryReminder(UUID farmId, UUID subscriptionId, UUID planId, Instant expiryAt,
                               int days, boolean cancellationPending) {
        String recipient = owner(farmId);
        if (recipient == null) return;
        boolean defaultAvailable = defaultAvailable(farmId);
        var offer = repository.planOffer(planId);
        String resolvedPlanName = offer != null ? offer.name() : planName(planId);
        var variables = new HashMap<>(Map.of("planName", resolvedPlanName, "expiryAt", expiryAt.toString(),
                "days", Integer.toString(days), "nextAccessState", defaultAvailable ? "FREE" : "READ_ONLY"));
        if (offer != null && "ACTIVE".equals(offer.status()) && offer.price() != null && offer.price().signum() > 0) {
            variables.put("renewalPrice", formatRenewalPrice(offer.price(), offer.billingPeriodMonths()));
        }
        if (cancellationPending && defaultAvailable) variables.put("downgradeAt", expiryAt.toString());
        enqueue("subscription-expiry:" + subscriptionId + ":P" + days + "D",
                EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER, recipient, variables, expiryAt);
    }

    private String formatRenewalPrice(java.math.BigDecimal price, Integer billingPeriodMonths) {
        Locale locale = Locale.forLanguageTag(properties.defaultLocale());
        String formatted = java.text.NumberFormat.getIntegerInstance(locale).format(price.longValue());
        int months = billingPeriodMonths == null || billingPeriodMonths < 1 ? 1 : billingPeriodMonths;
        if ("en".equals(locale.getLanguage())) {
            return months == 1 ? formatted + " VND / month" : formatted + " VND / " + months + " months";
        }
        return months == 1 ? formatted + " ₫ / tháng" : formatted + " ₫ / " + months + " tháng";
    }

    private String owner(UUID farmId) {
        return repository.verifiedOwner(farmId);
    }

    private boolean defaultAvailable(UUID farmId) {
        return !allocations.policyActive() || allocations.hasDefaultProof(farmId);
    }

    private String planName(UUID planId) {
        return repository.planName(planId);
    }

    private void enqueue(String key, EmailTemplate template, String recipient,
                         Map<String, String> variables, Instant expiryAt) {
        outbox.enqueue(key, new EmailTemplateRequest(template, recipient,
                Locale.forLanguageTag(properties.defaultLocale()), variables, Map.of(), expiryAt));
    }
}
