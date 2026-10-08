package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionLifecycleEmailPublisher {
    private final JdbcTemplate jdbc;
    private final EmailOutboxService outbox;
    private final EmailProperties properties;

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancellationScheduled(UUID farmId, UUID cancellationId, Instant effectiveAt) {
        String recipient = owner(farmId);
        if (recipient == null) return;
        enqueue("subscription-cancellation:" + farmId + ":scheduled:" + cancellationId,
                EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED, recipient,
                Map.of("planName", cancellationPlan(cancellationId), "effectiveAt", effectiveAt.toString()), null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void cancellationResolved(UUID farmId, UUID cancellationId, String status, Instant effectiveAt) {
        String recipient = owner(farmId);
        if (recipient == null) return;
        enqueue("subscription-cancellation:" + farmId + ":resolved:" + cancellationId,
                EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED, recipient,
                Map.of("planName", cancellationPlan(cancellationId), "status", status,
                        "changeType", "CANCELLATION", "effectiveAt", effectiveAt.toString()), null);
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
        Map<String, String> variables = cancellationPending
                ? Map.of("planName", planName(planId), "expiryAt", expiryAt.toString(),
                        "days", Integer.toString(days), "downgradeAt", expiryAt.toString())
                : Map.of("planName", planName(planId), "expiryAt", expiryAt.toString(),
                        "days", Integer.toString(days));
        enqueue("subscription-expiry:" + subscriptionId + ":P" + days + "D",
                EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER, recipient, variables, expiryAt);
    }

    private String owner(UUID farmId) {
        return jdbc.query("""
                SELECT u.email FROM farm_memberships m JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                  AND u.enabled=true AND u.email_verified=true
                ORDER BY m.created_at,m.id LIMIT 1
                """, (rs, row) -> rs.getString(1), farmId).stream().findFirst().orElse(null);
    }

    private String cancellationPlan(UUID cancellationId) {
        return jdbc.queryForObject("""
                SELECT p.name FROM farm_subscription_cancellations c
                JOIN farm_subscriptions s ON s.id=c.subscription_id
                JOIN service_plans p ON p.id=s.service_plan_id WHERE c.id=?
                """, String.class, cancellationId);
    }

    private String planName(UUID planId) {
        return jdbc.queryForObject("SELECT name FROM service_plans WHERE id=?", String.class, planId);
    }

    private void enqueue(String key, EmailTemplate template, String recipient,
                         Map<String, String> variables, Instant expiryAt) {
        outbox.enqueue(key, new EmailTemplateRequest(template, recipient,
                Locale.forLanguageTag(properties.defaultLocale()), variables, Map.of(), expiryAt));
    }
}
