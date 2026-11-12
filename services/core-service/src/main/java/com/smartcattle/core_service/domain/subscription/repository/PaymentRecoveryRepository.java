package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Candidate;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Claim;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Parked;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** All mutating operations run under the service's farm -> order -> recovery journal lock. */
@Repository
@RequiredArgsConstructor
public class PaymentRecoveryRepository {
    private final JdbcTemplate jdbc;

    public List<Candidate> candidates(Kind kind, int limit, Duration grace, Duration minInterval) {
        return candidates(kind,limit,grace,minInterval,true);
    }

    public List<Candidate> candidates(Kind kind,int limit,Duration grace,Duration minInterval,boolean allowUpgrades) {
        String query = source(kind) + upgradeFilter(kind,allowUpgrades) + due() + " ORDER BY COALESCE(r.next_attempt_at,o.created_at),o.id LIMIT ?";
        if (kind == Kind.RECONCILIATION) {
            return jdbc.query(query, (rs, n) -> new Candidate(kind, rs.getObject("farm_id", UUID.class),
                    rs.getObject("id", UUID.class), null), grace.toMillis(), minInterval.toMillis(), limit);
        }
        return jdbc.query(query, (rs, n) -> new Candidate(kind, rs.getObject("farm_id", UUID.class),
                rs.getObject("id", UUID.class), rs.getObject("payment_event_id", UUID.class)), limit);
    }

    public boolean eligible(Candidate candidate, Duration grace, Duration minInterval) {
        return eligible(candidate,grace,minInterval,true);
    }

    public boolean eligible(Candidate candidate,Duration grace,Duration minInterval,boolean allowUpgrades) {
        String query = "SELECT EXISTS(" + source(candidate.kind()) + upgradeFilter(candidate.kind(),allowUpgrades) + due() + " AND o.id=? AND o.farm_id=?";
        if (candidate.kind() == Kind.RECONCILIATION) {
            return Boolean.TRUE.equals(jdbc.queryForObject(query + ")", Boolean.class,
                    grace.toMillis(), minInterval.toMillis(), candidate.orderId(), candidate.farmId()));
        }
        return Boolean.TRUE.equals(jdbc.queryForObject(query + " AND s.payment_event_id=?)", Boolean.class,
                candidate.orderId(), candidate.farmId(), candidate.eventId()));
    }

    private String upgradeFilter(Kind kind,boolean allowed) {
        return kind==Kind.SETTLEMENT && !allowed ? " AND o.operation<>'UPGRADE' " : "";
    }

    public boolean upgrade(Candidate candidate) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM subscription_orders WHERE id=? AND farm_id=? AND operation='UPGRADE')",
                Boolean.class,candidate.orderId(),candidate.farmId()));
    }

    private String source(Kind kind) {
        if (kind == Kind.RECONCILIATION) return """
                SELECT o.id,o.farm_id FROM subscription_orders o
                LEFT JOIN subscription_payment_recovery r ON r.subscription_order_id=o.id AND r.kind='RECONCILIATION'
                WHERE o.status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
                  AND o.dispatch_token IS NOT NULL AND o.provider_request IS NOT NULL AND o.provider_channel IS NOT NULL
                  -- Releasing an unpaid checkout does not prove that money cannot arrive later.
                  AND o.settlement_applied_at IS NULL
                  AND o.dispatched_at <= clock_timestamp() - (? * interval '1 millisecond')
                  AND (o.reconciliation_checked_at IS NULL
                    OR o.reconciliation_checked_at <= clock_timestamp() - (? * interval '1 millisecond'))
                  AND NOT EXISTS (SELECT 1 FROM subscription_payment_settlements s WHERE s.subscription_order_id=o.id)
                """;
        return """
                SELECT o.id,o.farm_id,s.payment_event_id FROM subscription_payment_settlements s
                JOIN subscription_orders o ON o.id=s.subscription_order_id AND o.farm_id=s.farm_id
                LEFT JOIN subscription_payment_recovery r ON r.subscription_order_id=o.id AND r.kind='SETTLEMENT'
                WHERE s.status IN ('VERIFIED_PENDING_APPLY','RETRYABLE')
                """;
    }

    private String due() {
        return """
                AND (r.subscription_order_id IS NULL OR (r.state IN ('READY','LEASED')
                  AND r.next_attempt_at <= clock_timestamp()
                  AND (r.lease_until IS NULL OR r.lease_until <= clock_timestamp())))
                """;
    }

    public void lockOrder(Candidate candidate) {
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, candidate.farmId());
        jdbc.queryForObject("SELECT id FROM subscription_orders WHERE id=? AND farm_id=? FOR UPDATE",
                UUID.class, candidate.orderId(), candidate.farmId());
    }

    public Optional<Candidate> find(Kind kind, UUID orderId) {
        return jdbc.query("""
                SELECT o.farm_id,s.payment_event_id FROM subscription_orders o
                LEFT JOIN subscription_payment_settlements s ON s.subscription_order_id=o.id
                WHERE o.id=?
                """, (rs, n) -> new Candidate(kind, rs.getObject("farm_id", UUID.class), orderId,
                kind == Kind.SETTLEMENT ? rs.getObject("payment_event_id", UUID.class) : null), orderId)
                .stream().findFirst();
    }

    public List<Parked> parked(Kind kind, int limit) {
        return jdbc.query("""
                SELECT r.*,o.farm_id,s.payment_event_id FROM subscription_payment_recovery r
                JOIN subscription_orders o ON o.id=r.subscription_order_id
                LEFT JOIN subscription_payment_settlements s ON s.subscription_order_id=o.id
                WHERE r.state='OPERATOR_NEEDED' AND r.kind=?
                ORDER BY r.updated_at,r.subscription_order_id LIMIT ?
                """, (rs, n) -> new Parked(kind, rs.getObject("subscription_order_id", UUID.class),
                rs.getObject("farm_id", UUID.class), kind == Kind.SETTLEMENT ? rs.getObject("payment_event_id", UUID.class) : null,
                rs.getInt("attempt_count"), rs.getLong("total_attempt_count"), rs.getLong("version"),
                rs.getString("last_error"), rs.getTimestamp("updated_at").toInstant()), kind.name(), limit);
    }

    public Attempt lockAttempt(Candidate candidate) {
        jdbc.update("""
                INSERT INTO subscription_payment_recovery(kind,subscription_order_id,state,next_attempt_at)
                VALUES (?,?,'READY',clock_timestamp()) ON CONFLICT DO NOTHING
                """, candidate.kind().name(), candidate.orderId());
        return jdbc.queryForObject("""
                SELECT attempt_count,version,state FROM subscription_payment_recovery
                WHERE kind=? AND subscription_order_id=? FOR UPDATE
                """, (rs, n) -> new Attempt(rs.getInt("attempt_count"), rs.getLong("version"), rs.getString("state")),
                candidate.kind().name(), candidate.orderId());
    }

    public UUID claim(Candidate candidate, Duration lease, Duration abandonedBackoff) {
        UUID token = UUID.randomUUID();
        jdbc.update("""
                UPDATE subscription_payment_recovery SET state='LEASED',attempt_count=attempt_count+1,
                  total_attempt_count=total_attempt_count+1,lease_token=?,
                  lease_until=clock_timestamp() + (? * interval '1 millisecond'),
                  next_attempt_at=clock_timestamp() + (? * interval '1 millisecond'),
                  version=version+1,updated_at=clock_timestamp()
                WHERE kind=? AND subscription_order_id=?
                """, token, lease.toMillis(), lease.plus(abandonedBackoff).toMillis(), candidate.kind().name(), candidate.orderId());
        if (candidate.kind() == Kind.RECONCILIATION) {
            jdbc.update("UPDATE subscription_orders SET reconciliation_checked_at=clock_timestamp() WHERE id=? AND farm_id=?",
                    candidate.orderId(), candidate.farmId());
        }
        return token;
    }

    public boolean current(Claim claim) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM subscription_payment_recovery
                  WHERE kind=? AND subscription_order_id=? AND state='LEASED' AND lease_token=?
                    AND lease_until>clock_timestamp())
                """, Boolean.class, claim.candidate().kind().name(), claim.candidate().orderId(), claim.token()));
    }

    public void complete(Candidate candidate) { transition(candidate, "COMPLETE", null, null); }
    public void park(Candidate candidate, String reason) { transition(candidate, "OPERATOR_NEEDED", null, reason); }
    public void retry(Candidate candidate, Duration delay, String reason) { transition(candidate, "READY", delay, reason); }

    private void transition(Candidate candidate, String state, Duration delay, String reason) {
        jdbc.update("""
                UPDATE subscription_payment_recovery SET state=?,lease_token=NULL,lease_until=NULL,
                  next_attempt_at=CASE WHEN ?='READY' THEN clock_timestamp()+(? * interval '1 millisecond') ELSE NULL END,
                  last_error=?,version=version+1,updated_at=clock_timestamp()
                WHERE kind=? AND subscription_order_id=?
                """, state, state, delay == null ? 0 : delay.toMillis(), reason, candidate.kind().name(), candidate.orderId());
    }

    public boolean requeue(Candidate candidate, long expectedVersion, int previousAttempts, UUID actorId, String reason) {
        int changed = jdbc.update("""
                UPDATE subscription_payment_recovery SET state='READY',attempt_count=0,
                  next_attempt_at=clock_timestamp(),last_error=NULL,version=version+1,updated_at=clock_timestamp()
                WHERE kind=? AND subscription_order_id=? AND state='OPERATOR_NEEDED' AND version=?
                """, candidate.kind().name(), candidate.orderId(), expectedVersion);
        if (changed != 1) return false;
        jdbc.update("""
                INSERT INTO subscription_payment_recovery_audit(id,kind,subscription_order_id,actor_id,
                  previous_version,previous_attempt_count,reason)
                SELECT ?,kind,subscription_order_id,?,?,?,?
                FROM subscription_payment_recovery WHERE kind=? AND subscription_order_id=?
                """, UUID.randomUUID(), actorId, expectedVersion, previousAttempts, reason,
                candidate.kind().name(), candidate.orderId());
        return true;
    }

    public record Attempt(int count, long version, String state) { }
}
