package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PaymentReceiptEmailPublisher {
    private final JdbcTemplate jdbc;
    private final EmailOutboxService outbox;
    private final EmailProperties email;

    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(PendingSettlement settlement) {
        String recipient = jdbc.queryForObject("""
                SELECT u.email FROM subscription_orders o JOIN users u ON u.id=o.actor_id
                WHERE o.id=? AND o.farm_id=?
                """, String.class, settlement.orderId(), settlement.farmId());
        Instant appliedAt = jdbc.queryForObject("""
                SELECT applied_at FROM subscription_payment_settlements WHERE id=? AND status='APPLIED'
                """, Timestamp.class, settlement.settlementId()).toInstant();
        Timestamp scheduled = jdbc.query("""
                SELECT effective_at FROM farm_subscription_changes WHERE source_order_id=? AND status='SCHEDULED'
                ORDER BY effective_at LIMIT 1
                """, (rs, row) -> rs.getTimestamp(1), settlement.orderId()).stream().findFirst().orElse(null);
        String effectiveAt = scheduled == null ? appliedAt.toString() : scheduled.toInstant().toString();
        outbox.enqueue("payment-settlement:" + settlement.settlementId(), new EmailTemplateRequest(
                EmailTemplate.PAYMENT_RECEIPT, recipient, Locale.forLanguageTag(email.defaultLocale()),
                Map.of("planName", settlement.offer().name(),
                        "amount", Long.toString(settlement.paidAmount()), "currency", settlement.currency(),
                        "reference", settlement.providerReference(), "appliedAt", appliedAt.toString(),
                        "effectiveAt", effectiveAt), Map.of(), null));
    }
}
