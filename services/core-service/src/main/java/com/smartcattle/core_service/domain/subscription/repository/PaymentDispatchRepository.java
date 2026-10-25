package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class PaymentDispatchRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public long nextCode() {
        return jdbc.queryForObject("SELECT nextval('subscription_provider_order_code_seq')", Long.class);
    }

    public Ticket read(UUID farm, UUID order) {
        return jdbc.query("SELECT * FROM subscription_orders WHERE farm_id=? AND id=?", (rs, row) -> {
            try {
                String request = rs.getString("provider_request");
                String link = rs.getString("provider_link");
                String observation = rs.getString("provider_observation");
                return new Ticket(farm, order, rs.getObject("dispatch_token", UUID.class), rs.getString("provider_channel"),
                        false, rs.getString("status"), request == null ? null : json.readValue(request, CreateLink.class),
                        link == null ? null : json.readValue(link, PaymentLink.class),
                        observation == null ? null : json.readValue(observation, Observation.class));
            } catch (Exception failure) { throw new SQLException("Invalid stored payment dispatch", failure); }
        }, farm, order).getFirst();
    }

    public void begin(UUID farm, UUID order, UUID token, String channel, CreateLink request) {
        jdbc.update("""
            UPDATE subscription_orders SET status='CREATING',provider_order_code=?,provider_channel=?,dispatch_token=?,
                dispatched_at=?,provider_request=?::jsonb WHERE farm_id=? AND id=? AND status='PREPARED'
            """, request.orderCode(), channel, token, Timestamp.from(Instant.now()), encode(request), farm, order);
    }

    public void finish(Ticket ticket, PaymentLink link) {
        jdbc.update("""
            UPDATE subscription_orders SET status=?,provider_link=?::jsonb
            WHERE farm_id=? AND id=? AND dispatch_token=? AND status IN ('CREATING','RECONCILIATION_REQUIRED')
            """, link == null ? "RECONCILIATION_REQUIRED" : "PENDING", link == null ? null : encode(link),
                ticket.farmId(), ticket.orderId(), ticket.token());
    }

    public void recordObservation(Ticket ticket, Observation observation) {
        jdbc.update("""
            UPDATE subscription_orders SET provider_observation=evidence.body,reconciliation_checked_at=now(),
                checkout_resolved_at=CASE WHEN
                    evidence.body->>'status' IN ('CANCELLED','EXPIRED','FAILED')
                    AND evidence.body->'amountPaid'='0'::jsonb
                    AND evidence.body->'amountRemaining'=evidence.body->'amount'
                    THEN COALESCE(checkout_resolved_at,now()) ELSE checkout_resolved_at END
            FROM (SELECT ?::jsonb AS body) evidence
            WHERE farm_id=? AND id=? AND dispatch_token=?
                AND status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
        """, encode(observation), ticket.farmId(), ticket.orderId(), ticket.token());
    }

    public boolean claimReconciliation(Ticket ticket, Duration minInterval) {
        long intervalMillis = minInterval.toMillis();
        return jdbc.update("""
            UPDATE subscription_orders SET reconciliation_checked_at=now()
            WHERE farm_id=? AND id=? AND dispatch_token=?
                AND status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
                AND (reconciliation_checked_at IS NULL
                    OR reconciliation_checked_at <= now() - (? * interval '1 millisecond'))
                AND NOT EXISTS (SELECT 1 FROM subscription_payment_recovery r
                    WHERE r.kind='RECONCILIATION' AND r.subscription_order_id=subscription_orders.id
                      AND r.state='LEASED' AND r.lease_until>clock_timestamp())
            """, ticket.farmId(), ticket.orderId(), ticket.token(), intervalMillis) == 1;
    }

    public void recordReconciliationAttempt(Ticket ticket) {
        jdbc.update("""
            UPDATE subscription_orders SET reconciliation_checked_at=now()
            WHERE farm_id=? AND id=? AND dispatch_token=?
                AND status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
            """, ticket.farmId(), ticket.orderId(), ticket.token());
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception failure) { throw new IllegalStateException("Cannot encode payment dispatch"); }
    }
}
