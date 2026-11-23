package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Source evidence for quotes, not authorization and not a grant of credit. Caller owns Owner checks. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class UpgradeBasisRepository {
    private static final int MAX_COVERAGE_TERMS = 500;
    private final JdbcTemplate jdbc;
    private final EntitlementPolicyCodec policies;

    record PaidCoverage(UUID termId, UUID sourceOrderId, UUID settlementId, UUID planId,
                        long recognizedVnd, int billingPeriodMonths, Instant start, Instant end, PolicySnapshot policy, Instant pricingStart) { }
    private record Captured(UUID termId, UUID orderId, UUID settlementId, long recognizedVnd,
                            int months, PolicySnapshot policy) { }

    List<PaidCoverage> requireCoverage(UUID farm, Instant at) {
        return collectCoverage(farm,at);
    }

    /** Validation failure must not poison the enclosing transaction that retains paid funds for reconciliation. */
    Optional<List<PaidCoverage>> availableCoverage(UUID farm, Instant at) {
        try { return Optional.of(collectCoverage(farm,at)); }
        catch (AppException invalid) { return Optional.empty(); }
    }

    private List<PaidCoverage> collectCoverage(UUID farm, Instant at) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Monetary basis requires a caller transaction");
        }
        if (farm == null || at == null) throw unavailable();
        jdbc.execute("SET LOCAL lock_timeout='5s'");
        if (jdbc.query("SELECT id FROM farms WHERE id=? FOR UPDATE", (row, index) -> row.getObject(1, UUID.class), farm).isEmpty()) {
            throw unavailable();
        }
        // LEFT JOIN is essential: a missing/invalid future payment must block, never disappear from credit.
        List<PaidCoverage> coverage = jdbc.query("""
                SELECT t.id,t.source_order_id,t.service_plan_id,t.effective_at,t.expires_at,t.policy_snapshot,
                    t.policy_revision,t.policy_origin,o.offer->>'currency' AS offer_currency,
                    o.offer->>'billingPeriodMonths' AS offer_months,o.offer->>'defaultPlan' AS default_plan,
                    o.entitlement_policy_snapshot AS order_policy,o.entitlement_policy_revision AS order_revision,
                    o.settlement_applied_at,s.id AS settlement_id,s.status AS settlement_status,
                    s.paid_amount,s.expected_amount,s.currency,s.applied_at,e.state AS event_state,
                    e.amount AS event_amount,e.currency AS event_currency,e.provider_success,e.processed_at,
                    o.operation,o.status AS order_status,m.source_upgrade_quote_id,m.recognized_vnd AS upgrade_recognized,
                    m.pricing_effective_at,m.captured_effective_at,m.captured_expires_at,
                    a.quote_id AS applied_quote,a.order_id AS applied_order,a.term_id AS applied_term,
                    a.recognized_service_vnd,a.cash_paid_vnd,a.funding_kind,q.status AS quote_status,
                    a.source_settlement_id AS upgrade_settlement_id,a.source_payment_event_id AS upgrade_event_id,
                    a.provider_paid_at,q.response_snapshot->>'cashDueVnd' AS upgrade_cash_due
                FROM farm_entitlement_terms t
                LEFT JOIN subscription_orders o ON o.id=t.source_order_id AND o.farm_id=t.farm_id AND o.plan_id=t.service_plan_id
                LEFT JOIN subscription_payment_settlements s ON s.subscription_order_id=o.id AND s.farm_id=t.farm_id
                LEFT JOIN subscription_payment_events e ON e.id=s.payment_event_id AND e.subscription_order_id=o.id
                LEFT JOIN subscription_monetary_segments m ON m.term_id=t.id AND m.farm_id=t.farm_id
                LEFT JOIN subscription_upgrade_applications a ON a.quote_id=m.source_upgrade_quote_id AND a.farm_id=t.farm_id
                LEFT JOIN subscription_upgrade_quotes q ON q.id=a.quote_id AND q.farm_id=a.farm_id
                WHERE t.farm_id=? AND t.expires_at>? AND t.converted_at IS NULL
                ORDER BY t.effective_at,t.id LIMIT ?
                """, (row, index) -> paid(row), farm, Timestamp.from(at), MAX_COVERAGE_TERMS + 1);
        if (coverage.isEmpty() || coverage.size() > MAX_COVERAGE_TERMS || coverage.getFirst().start().isAfter(at)) {
            throw unavailable();
        }
        Instant previousEnd = null;
        for (PaidCoverage term : coverage) {
            if (previousEnd != null && term.start().isBefore(previousEnd)) throw unavailable();
            previousEnd = term.end();
        }
        var existing = new HashMap<UUID, Captured>();
        jdbc.query("""
                SELECT m.* FROM subscription_monetary_segments m
                JOIN farm_entitlement_terms t ON t.id=m.term_id AND t.farm_id=m.farm_id
                WHERE m.farm_id=? AND t.expires_at>? AND t.converted_at IS NULL
                """, (row, index) -> {
                    Captured capture = new Captured(row.getObject("term_id", UUID.class), row.getObject("source_order_id", UUID.class),
                            row.getObject("source_settlement_id", UUID.class), row.getLong("recognized_vnd"),
                            row.getInt("billing_period_months"), snapshot(row, "policy_snapshot", "policy_revision", "service_plan_id"));
                    existing.put(capture.termId(), capture);
                    return capture;
                }, farm, Timestamp.from(at));
        for (PaidCoverage term : coverage) {
            Captured capture = existing.get(term.termId());
            if (capture != null && (!capture.orderId().equals(term.sourceOrderId()) || !Objects.equals(capture.settlementId(), term.settlementId())
                    || capture.recognizedVnd() != term.recognizedVnd() || capture.months() != term.billingPeriodMonths()
                    || !capture.policy().equals(term.policy()))) throw unavailable();
        }
        jdbc.batchUpdate("""
                INSERT INTO subscription_monetary_segments(term_id,farm_id,source_order_id,source_settlement_id,
                    service_plan_id,recognized_vnd,currency,billing_period_months,policy_revision,policy_snapshot,
                    captured_effective_at,captured_expires_at)
                VALUES (?,?,?,?,?,?,'VND',?,?,?::jsonb,?,?) ON CONFLICT(term_id) DO NOTHING
                """, coverage.stream().filter(term -> !existing.containsKey(term.termId())).toList(), 100,
                (statement, term) -> {
                    statement.setObject(1, term.termId()); statement.setObject(2, farm);
                    statement.setObject(3, term.sourceOrderId()); statement.setObject(4, term.settlementId());
                    statement.setObject(5, term.planId()); statement.setLong(6, term.recognizedVnd());
                    statement.setInt(7, term.billingPeriodMonths()); statement.setLong(8, term.policy().policyRevision());
                    statement.setString(9, policies.encode(term.policy().policy()));
                    statement.setTimestamp(10, Timestamp.from(term.start())); statement.setTimestamp(11, Timestamp.from(term.end()));
                });
        return List.copyOf(coverage);
    }

    private PaidCoverage paid(ResultSet row) throws SQLException {
        if (row.getObject("source_upgrade_quote_id") != null) return "CASH".equals(row.getString("funding_kind"))?cashFunded(row):creditFunded(row);
        if (!"EXPLICIT".equals(row.getString("policy_origin")) || row.getObject("source_order_id") == null
                || !"APPLIED".equals(row.getString("settlement_status")) || !"APPLIED".equals(row.getString("event_state"))
                || !row.getBoolean("provider_success") || row.getTimestamp("applied_at") == null
                || row.getTimestamp("settlement_applied_at") == null || row.getTimestamp("processed_at") == null
                || !"VND".equals(row.getString("currency")) || !"VND".equals(row.getString("offer_currency"))
                || !"VND".equals(row.getString("event_currency")) || !"false".equals(row.getString("default_plan"))) throw unavailable();
        long paid = row.getLong("paid_amount");
        if (paid <= 0 || paid != row.getLong("expected_amount") || paid != row.getLong("event_amount")) throw unavailable();
        int months;
        try { months = Integer.parseInt(row.getString("offer_months")); }
        catch (NumberFormatException invalid) { throw unavailable(); }
        if (months < 1) throw unavailable();
        PolicySnapshot policy = snapshot(row, "policy_snapshot", "policy_revision", "service_plan_id");
        PolicySnapshot orderPolicy = snapshot(row, "order_policy", "order_revision", "service_plan_id");
        if (!policy.equals(orderPolicy)) throw unavailable();
        return new PaidCoverage(row.getObject("id", UUID.class), row.getObject("source_order_id", UUID.class),
                row.getObject("settlement_id", UUID.class), row.getObject("service_plan_id", UUID.class), paid, months,
                row.getTimestamp("effective_at").toInstant(), row.getTimestamp("expires_at").toInstant(), policy,
                row.getTimestamp("effective_at").toInstant());
    }

    private PaidCoverage creditFunded(ResultSet row) throws SQLException {
        if (!"CREDIT_APPLIED".equals(row.getString("order_status")) || !"CREDIT".equals(row.getString("funding_kind"))
                || row.getLong("cash_paid_vnd")!=0) throw unavailable();
        return appliedUpgrade(row);
    }

    private PaidCoverage cashFunded(ResultSet row) throws SQLException {
        if (!"APPLIED".equals(row.getString("settlement_status")) || !"APPLIED".equals(row.getString("event_state"))
                || !row.getBoolean("provider_success") || row.getTimestamp("applied_at")==null || row.getTimestamp("processed_at")==null
                || !Objects.equals(row.getObject("upgrade_settlement_id"),row.getObject("settlement_id"))
                || row.getObject("upgrade_event_id")==null || row.getTimestamp("provider_paid_at")==null
                || row.getLong("cash_paid_vnd")<=0 || row.getLong("cash_paid_vnd")!=row.getLong("paid_amount")
                || row.getLong("paid_amount")!=row.getLong("expected_amount") || row.getLong("paid_amount")!=row.getLong("event_amount")
                || !Long.toString(row.getLong("cash_paid_vnd")).equals(row.getString("upgrade_cash_due"))
                || !"VND".equals(row.getString("currency")) || !"VND".equals(row.getString("event_currency"))) throw unavailable();
        return appliedUpgrade(row);
    }

    private PaidCoverage appliedUpgrade(ResultSet row) throws SQLException {
        if (!"EXPLICIT".equals(row.getString("policy_origin")) || !"UPGRADE".equals(row.getString("operation"))
                || !"APPLIED".equals(row.getString("quote_status"))
                || !Objects.equals(row.getObject("source_order_id"), row.getObject("applied_order"))
                || !Objects.equals(row.getObject("id"), row.getObject("applied_term"))
                || row.getTimestamp("settlement_applied_at") == null || !"VND".equals(row.getString("offer_currency"))
                || !"false".equals(row.getString("default_plan"))
                || row.getLong("upgrade_recognized") != row.getLong("recognized_service_vnd")
                || !Objects.equals(row.getTimestamp("effective_at"), row.getTimestamp("captured_effective_at"))
                || !Objects.equals(row.getTimestamp("expires_at"), row.getTimestamp("captured_expires_at"))) throw unavailable();
        Instant pricing = row.getTimestamp("pricing_effective_at") == null ? null : row.getTimestamp("pricing_effective_at").toInstant();
        Instant start = row.getTimestamp("effective_at").toInstant();
        if (pricing == null || pricing.isAfter(start)) throw unavailable();
        PolicySnapshot policy = snapshot(row, "policy_snapshot", "policy_revision", "service_plan_id");
        if (!policy.equals(snapshot(row, "order_policy", "order_revision", "service_plan_id"))) throw unavailable();
        int months;
        try { months = Integer.parseInt(row.getString("offer_months")); }
        catch (NumberFormatException invalid) { throw unavailable(); }
        if (months < 1) throw unavailable();
        return new PaidCoverage(row.getObject("id", UUID.class), row.getObject("source_order_id", UUID.class), null,
                row.getObject("service_plan_id", UUID.class), row.getLong("upgrade_recognized"), months, start,
                row.getTimestamp("expires_at").toInstant(), policy, pricing);
    }

    private PolicySnapshot snapshot(ResultSet row, String json, String revision, String plan) throws SQLException {
        if (row.getString(json) == null || row.getLong(revision) <= 0) throw unavailable();
        try { return new PolicySnapshot(row.getObject(plan, UUID.class), row.getLong(revision), policies.decode(row.getString(json))); }
        catch (AppException invalid) { throw unavailable(); }
    }

    private static AppException unavailable() {
        return new AppException(ErrorCode.CONFLICT, "Purchased monetary coverage requires reconciliation");
    }
}
