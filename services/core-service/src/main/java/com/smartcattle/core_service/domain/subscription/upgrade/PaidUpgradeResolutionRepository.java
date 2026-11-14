package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Choice;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.ChoiceReceipt;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Outcome;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.OutcomeReceipt;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.State;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.View;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class PaidUpgradeResolutionRepository {
    private final JdbcTemplate jdbc;
    record Source(UUID orderId, UUID quoteId, UUID settlementId, UUID eventId, long paidVnd, String eventHash) { }
    record Parent(UUID id, UUID quoteId, UUID settlementId, UUID eventId, long amount, String fingerprint, long version, String state) { }
    record Replay(String fingerprint, ChoiceReceipt receipt) { }
    record OperatorReplay(String fingerprint, OutcomeReceipt receipt) { }

    void lockOrderScope(UUID farm, UUID order) {
        if (!jdbc.queryForList("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm).isEmpty()) {
            jdbc.queryForList("SELECT id FROM subscription_orders WHERE id=? AND farm_id=? FOR UPDATE", UUID.class, order, farm);
        }
    }

    Optional<Source> lockSource(UUID farm, UUID order) {
        return source(farm, order, true);
    }

    Optional<Source> eligibleSource(UUID farm, UUID order) {
        return source(farm, order, false);
    }

    private Optional<Source> source(UUID farm, UUID order, boolean lock) {
        String sql = """
                SELECT o.id AS order_id,q.id AS quote_id,s.id AS settlement_id,e.id AS event_id,s.paid_amount,e.event_hash
                FROM subscription_orders o
                JOIN subscription_payment_settlements s ON s.subscription_order_id=o.id AND s.farm_id=o.farm_id
                JOIN subscription_payment_events e ON e.id=s.payment_event_id AND e.subscription_order_id=o.id
                JOIN subscription_upgrade_quotes q ON q.id=o.upgrade_quote_id AND q.farm_id=o.farm_id AND q.checkout_order_id=o.id
                WHERE o.farm_id=? AND o.id=? AND o.operation='UPGRADE' AND o.settlement_applied_at IS NULL
                  AND o.status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
                  AND s.status='REQUIRES_RECONCILIATION' AND s.applied_at IS NULL
                  AND (q.status='REQUIRES_RECONCILIATION' OR (q.status='CANCELLED' AND EXISTS (
                    SELECT 1 FROM subscription_upgrade_checkout_closures c
                    WHERE c.quote_id=q.id AND c.farm_id=o.farm_id AND c.order_id=o.id)))
                  AND e.state='VERIFIED' AND e.provider_success=true AND s.currency='VND' AND e.currency='VND'
                  AND s.paid_amount>0 AND s.paid_amount=s.expected_amount AND s.paid_amount=e.amount AND s.paid_amount=o.payable_vnd
                  AND q.response_snapshot->>'cashDueVnd'=s.paid_amount::text
                  AND o.provider_channel=e.provider_channel AND o.provider_order_code=e.provider_order_code
                  AND o.provider_request->>'amount'=s.paid_amount::text
                  AND (o.provider_link IS NULL OR o.provider_link->>'paymentLinkId'=e.payment_link_id)
                  AND NOT EXISTS(SELECT 1 FROM subscription_upgrade_applications a WHERE a.order_id=o.id OR a.quote_id=q.id)
                """;
        return jdbc.query(lock ? sql + " FOR UPDATE OF o,s,e,q" : sql,
                (r, n) -> new Source(r.getObject("order_id", UUID.class), r.getObject("quote_id", UUID.class),
                        r.getObject("settlement_id", UUID.class), r.getObject("event_id", UUID.class), r.getLong("paid_amount"), r.getString("event_hash")), farm, order)
                .stream().findFirst();
    }

    private static final String VIEW = """
            SELECT p.id,p.farm_id,p.order_id,p.current_version,p.state,p.paid_amount_vnd,c.choice
            FROM subscription_payment_resolutions p JOIN subscription_payment_resolution_choices c
              ON c.resolution_id=p.id AND c.farm_id=p.farm_id AND c.version=p.current_version
            """;

    Optional<View> view(UUID farm, UUID order) {
        return jdbc.query(VIEW + " WHERE p.farm_id=? AND p.order_id=?", this::view, farm, order).stream().findFirst();
    }

    List<View> awaitingOperators(int limit, int offset) {
        return jdbc.query(VIEW + """
                WHERE p.state IN ('REQUESTED','REFUND_APPROVED')
                ORDER BY c.requested_at,p.id LIMIT ? OFFSET ?
                """, this::view, limit, offset);
    }

    private View view(ResultSet r, int n) throws SQLException {
        return new View(r.getObject("id", UUID.class), r.getObject("farm_id", UUID.class), r.getObject("order_id", UUID.class),
                r.getLong("current_version"), Choice.valueOf(r.getString("choice")), State.valueOf(r.getString("state")), r.getLong("paid_amount_vnd"));
    }
    Optional<Parent> parent(UUID farm, UUID order) {
        return jdbc.query("SELECT * FROM subscription_payment_resolutions WHERE farm_id=? AND order_id=? FOR UPDATE", (r, n) ->
                new Parent(r.getObject("id", UUID.class), r.getObject("quote_id", UUID.class), r.getObject("settlement_id", UUID.class),
                        r.getObject("payment_event_id", UUID.class), r.getLong("paid_amount_vnd"), r.getString("source_fingerprint"),
                        r.getLong("current_version"), r.getString("state")), farm, order).stream().findFirst();
    }
    Optional<Replay> replay(UUID farm, UUID actor, String key) {
        return jdbc.query("""
                SELECT c.*,p.order_id,p.paid_amount_vnd FROM subscription_payment_resolution_choices c
                JOIN subscription_payment_resolutions p ON p.id=c.resolution_id AND p.farm_id=c.farm_id
                WHERE c.farm_id=? AND c.actor_id=? AND c.idempotency_key=?
                """, (r, n) -> new Replay(r.getString("request_fingerprint"), new ChoiceReceipt(r.getObject("resolution_id", UUID.class),
                        farm, r.getObject("order_id", UUID.class), r.getLong("version"), Choice.valueOf(r.getString("choice")),
                        r.getLong("paid_amount_vnd"), r.getTimestamp("requested_at").toInstant())), farm, actor, key).stream().findFirst();
    }
    void create(UUID id, UUID farm, Source source, String fingerprint, Instant at) {
        jdbc.update("""
                INSERT INTO subscription_payment_resolutions(id,farm_id,order_id,quote_id,settlement_id,payment_event_id,
                    paid_amount_vnd,currency,source_fingerprint,current_version,created_at)
                VALUES (?,?,?,?,?,?,?,'VND',?,1,?)
                """, id, farm, source.orderId(), source.quoteId(), source.settlementId(), source.eventId(), source.paidVnd(), fingerprint, Timestamp.from(at));
    }
    void advance(UUID id, long expected) {
        if (jdbc.update("UPDATE subscription_payment_resolutions SET current_version=current_version+1 WHERE id=? AND state='REQUESTED' AND current_version=?", id, expected) != 1)
            throw new IllegalStateException("Payment resolution choice changed under its farm lock");
    }
    void choice(ChoiceReceipt receipt, UUID actor, String key, String fingerprint, String reason) {
        jdbc.update("""
                INSERT INTO subscription_payment_resolution_choices(resolution_id,farm_id,version,actor_id,choice,reason,
                    idempotency_key,request_fingerprint,requested_at) VALUES (?,?,?,?,?,?,?,?,?)
                """, receipt.resolutionId(), receipt.farmId(), receipt.version(), actor, receipt.choice().name(), reason, key, fingerprint, Timestamp.from(receipt.requestedAt()));
    }

    Choice currentChoice(Parent parent) {
        return Choice.valueOf(jdbc.queryForObject("""
                SELECT choice FROM subscription_payment_resolution_choices WHERE resolution_id=? AND version=?
                """, String.class, parent.id(), parent.version()));
    }

    Optional<OperatorReplay> action(UUID farm, UUID order, int step) {
        return jdbc.query("""
                SELECT a.* FROM subscription_payment_resolution_actions a JOIN subscription_payment_resolutions p
                  ON p.id=a.resolution_id AND p.farm_id=a.farm_id
                WHERE p.farm_id=? AND p.order_id=? AND a.step=?
                """, (r, n) -> new OperatorReplay(r.getString("request_fingerprint"), new OutcomeReceipt(
                        r.getObject("resolution_id", UUID.class), farm, order, r.getLong("choice_version"),
                        Choice.valueOf(r.getString("choice")), Outcome.valueOf(r.getString("outcome")),
                        r.getLong("paid_amount_vnd"), r.getTimestamp("recorded_at").toInstant())), farm, order, step).stream().findFirst();
    }

    boolean record(OutcomeReceipt receipt, int step, UUID actor, String key, String fingerprint, String reference,
                   String reason, UUID creditEntry) {
        try {
            return jdbc.update("""
                INSERT INTO subscription_payment_resolution_actions(resolution_id,farm_id,choice_version,choice,step,outcome,
                    paid_amount_vnd,actor_id,idempotency_key,request_fingerprint,evidence_reference,reason,credit_entry_id,recorded_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """, receipt.resolutionId(), receipt.farmId(), receipt.version(), receipt.choice().name(), step,
                receipt.outcome().name(), receipt.paidAmountVnd(), actor, key, fingerprint, reference, reason, creditEntry,
                Timestamp.from(receipt.recordedAt())) == 1;
        } catch (DuplicateKeyException reusedEvidence) {
            // ON CONFLICT cannot suppress a conflict raised by the cross-workflow refund registry trigger.
            // The caller immediately raises its existing domain conflict and rolls back the whole decision.
            return false;
        }
    }

    void transition(Parent parent, Outcome outcome) {
        requireOne(jdbc.update("""
                UPDATE subscription_payment_resolutions SET state=? WHERE id=? AND current_version=? AND state=?
                """, outcome.name(), parent.id(), parent.version(), parent.state()));
    }

    void finishWithoutApplication(UUID farm, Source source) {
        requireOne(jdbc.update("""
                UPDATE subscription_orders SET status='PAYMENT_RESOLVED'
                WHERE id=? AND farm_id=? AND operation='UPGRADE' AND settlement_applied_at IS NULL
                  AND status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
                """, source.orderId(), farm));
        requireOne(jdbc.update("""
                UPDATE subscription_upgrade_quotes SET status='RESOLVED'
                WHERE id=? AND farm_id=? AND checkout_order_id=? AND status IN ('REQUIRES_RECONCILIATION','CANCELLED')
                """, source.quoteId(), farm, source.orderId()));
        requireOne(jdbc.update("""
                UPDATE subscription_payment_settlements SET status='RESOLVED_WITHOUT_APPLICATION'
                WHERE id=? AND farm_id=? AND subscription_order_id=? AND payment_event_id=?
                  AND status='REQUIRES_RECONCILIATION' AND applied_at IS NULL
                """, source.settlementId(), farm, source.orderId(), source.eventId()));
        fenceRecovery(source.orderId());
    }

    void fenceRecovery(UUID order) {
        jdbc.update("""
                UPDATE subscription_payment_recovery SET state='COMPLETE',lease_token=NULL,lease_until=NULL,
                    next_attempt_at=NULL,version=version+1,updated_at=clock_timestamp()
                WHERE subscription_order_id=? AND state<>'COMPLETE'
                """, order);
    }

    private void requireOne(int updated) {
        if (updated != 1) throw new IllegalStateException("Payment resolution source changed under its farm lock");
    }
}
