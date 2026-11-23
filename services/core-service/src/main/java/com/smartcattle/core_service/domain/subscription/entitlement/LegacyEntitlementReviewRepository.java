package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.CoverageIssue;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class LegacyEntitlementReviewRepository {
    private final JdbcTemplate jdbc;

    // Subtract recorded same-plan policy intervals, including post-cutoff explicit
    // renewals. A folded subscription must never turn a new explicit term into legacy.
    private static final String CANDIDATES = """
            SELECT i.source_id,i.farm_id,i.service_plan_id,i.subscription_id,i.source_order_id,
                lower(segment) AS effective_at,upper(segment) AS expires_at
            FROM subscription_entitlement_legacy_inventory i
            LEFT JOIN farm_subscription_changes changed ON i.source_kind='CHANGE' AND changed.id=i.source_id
                AND changed.farm_id=i.farm_id AND changed.service_plan_id=i.service_plan_id
                AND changed.source_order_id=i.source_order_id
            CROSS JOIN LATERAL (SELECT
                CASE WHEN i.source_kind='CHANGE' THEN changed.effective_at ELSE i.effective_at END AS start_at,
                CASE WHEN i.source_kind='CHANGE' THEN changed.expires_at ELSE i.expires_at END AS end_at) timing
            CROSS JOIN LATERAL (SELECT range_agg(tstzrange(t.effective_at,t.expires_at,'[)')) AS covered
                FROM farm_entitlement_terms t
                WHERE t.farm_id=i.farm_id AND t.service_plan_id=i.service_plan_id) existing
            CROSS JOIN LATERAL unnest(tstzmultirange(tstzrange(timing.start_at,timing.end_at,'[)'))
                - COALESCE(existing.covered,'{}'::tstzmultirange)) AS segment
            WHERE i.source_kind<>'DISPATCH' AND i.expires_at IS NOT NULL AND i.reviewed_at IS NULL
                AND (i.source_kind<>'CHANGE' OR (changed.id IS NOT NULL
                    AND changed.expires_at-changed.effective_at=i.expires_at-i.effective_at))
            """;
    private static final String COVERAGE = "WITH candidates AS (" + CANDIDATES + """
            ), coverage AS (
                SELECT farm_id,service_plan_id,source_order_id,
                    tstzrange(effective_at,LEAST(expires_at,COALESCE(converted_at,expires_at)),'[)') AS period
                FROM farm_entitlement_terms
                WHERE effective_at<LEAST(expires_at,COALESCE(converted_at,expires_at))
                UNION ALL
                SELECT farm_id,service_plan_id,source_order_id,tstzrange(effective_at,expires_at,'[)')
                FROM candidates
            )
            """;

    public void lockRollout() {
        jdbc.queryForObject("SELECT id FROM subscription_entitlement_rollout WHERE id=1 FOR UPDATE", Integer.class);
    }

    public void lockFarms() {
        jdbc.query("SELECT id FROM farms ORDER BY id FOR UPDATE", (rs, row) -> rs.getObject(1, UUID.class));
    }

    public int insertLegacyTerm(UUID id, UUID farm, UUID plan, UUID subscription, UUID order, Timestamp start, Timestamp end) {
        return jdbc.update("""
                    INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,source_order_id,
                        effective_at,expires_at,policy_origin)
                    VALUES (?,?,?,?,?,?,?,'LEGACY_COMPAT')
                    """, id, farm, plan, subscription, order,
                    start, end);
    }

    public int markInventoryReviewed(Timestamp now) {
        return jdbc.update("UPDATE subscription_entitlement_legacy_inventory SET reviewed_at=? WHERE reviewed_at IS NULL",
                now);
    }

    public int markLegacyReviewed() {
        return jdbc.update("UPDATE subscription_entitlement_rollout SET legacy_reviewed=true WHERE id=1");
    }

    public Timestamp migrationCutoff() {
        return jdbc.queryForObject("SELECT migration_cutoff FROM subscription_entitlement_rollout WHERE id=1",
                Timestamp.class);
    }

    public List<Candidate> candidates() {
        return jdbc.query(CANDIDATES + " ORDER BY i.farm_id,effective_at,i.source_id",
                (rs, row) -> new Candidate(rs.getObject("farm_id", UUID.class), rs.getObject("service_plan_id", UUID.class),
                        rs.getObject("subscription_id", UUID.class), rs.getObject("source_order_id", UUID.class),
                        rs.getTimestamp("effective_at").toInstant(), rs.getTimestamp("expires_at").toInstant()));
    }

    public List<CoverageIssue> indefiniteCoverage() {
        return jdbc.query("""
                SELECT DISTINCT farm_id,source_order_id FROM subscription_entitlement_legacy_inventory
                WHERE source_kind='SUBSCRIPTION' AND expires_at IS NULL
                """, (rs, row) -> new CoverageIssue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), "INDEFINITE_PAID_COVERAGE"));
    }

    public List<CoverageIssue> mismatchedChangeEvidence() {
        return jdbc.query("""
                SELECT i.farm_id,i.source_order_id FROM subscription_entitlement_legacy_inventory i
                LEFT JOIN farm_subscription_changes c ON c.id=i.source_id AND c.farm_id=i.farm_id
                    AND c.service_plan_id=i.service_plan_id AND c.source_order_id=i.source_order_id
                WHERE i.source_kind='CHANGE' AND (c.id IS NULL
                    OR c.expires_at-c.effective_at<>i.expires_at-i.effective_at)
                """, (rs, row) -> new CoverageIssue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), "LEGACY_CHANGE_EVIDENCE_MISMATCH"));
    }

    public List<CoverageIssue> overlappingCoverage() {
        return jdbc.query(COVERAGE + """
                , numbered AS (SELECT *,row_number() OVER () AS n FROM coverage)
                SELECT DISTINCT a.farm_id,a.source_order_id FROM numbered a JOIN numbered b
                    ON a.farm_id=b.farm_id AND a.n<b.n AND a.period && b.period
                """, (rs, row) -> new CoverageIssue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), "OVERLAPPING_PAID_COVERAGE"));
    }

    public List<CoverageIssue> ambiguousOrderCoverage() {
        return jdbc.query("WITH candidates AS (" + CANDIDATES + """
                ) SELECT farm_id,source_order_id FROM candidates WHERE source_order_id IS NOT NULL
                GROUP BY farm_id,source_order_id HAVING count(*)>1
                UNION SELECT c.farm_id,c.source_order_id FROM candidates c JOIN farm_entitlement_terms t
                    ON t.source_order_id=c.source_order_id
                """, (rs, row) -> new CoverageIssue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), "AMBIGUOUS_ORDER_COVERAGE"));
    }

    public List<CoverageIssue> uncoveredPaidCoverage(Timestamp now1, Timestamp now2, Timestamp now3, Timestamp now4) {
        return jdbc.query(COVERAGE + """
                SELECT s.farm_id,NULL::uuid AS order_id,CASE WHEN s.expires_at IS NULL THEN 'INDEFINITE_PAID_COVERAGE'
                    ELSE 'UNCOVERED_PAID_SUBSCRIPTION' END AS reason
                FROM farm_subscriptions s JOIN service_plans p ON p.id=s.service_plan_id
                WHERE NOT p.is_default AND (s.expires_at IS NULL OR s.expires_at>?)
                    AND NOT (s.status='EXPIRED' AND EXISTS (
                        SELECT 1 FROM farm_entitlement_terms t
                        JOIN subscription_upgrade_applications a ON a.quote_id=t.converted_by_quote_id AND a.farm_id=t.farm_id
                        WHERE t.subscription_id=s.id AND t.farm_id=s.farm_id))
                    AND (s.expires_at IS NULL OR NOT COALESCE((SELECT range_agg(c.period) FROM coverage c
                        WHERE c.farm_id=s.farm_id AND c.service_plan_id=s.service_plan_id)
                        @> tstzrange(GREATEST(s.started_at,?::timestamptz),s.expires_at,'[)'),false))
                UNION ALL
                SELECT s.farm_id,s.source_order_id,'UNCOVERED_PAID_CHANGE'
                FROM farm_subscription_changes s WHERE s.status IN ('SCHEDULED','RETRYABLE','APPLIED') AND s.expires_at>?
                    AND NOT COALESCE((SELECT range_agg(c.period) FROM coverage c
                        WHERE c.farm_id=s.farm_id AND c.service_plan_id=s.service_plan_id)
                        @> tstzrange(GREATEST(s.effective_at,?::timestamptz),s.expires_at,'[)'),false)
                """, (rs, row) -> new CoverageIssue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3)),
                now1, now2, now3, now4);
    }

    public List<CoverageIssue> unconfiguredOrders() {
        return jdbc.query("""
                SELECT farm_id,id FROM subscription_orders
                WHERE entitlement_policy_origin='UNCONFIGURED' AND (status<>'EXPIRED' OR dispatched_at IS NOT NULL)
                """, (rs, row) -> new CoverageIssue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), "UNCONFIGURED_ORDER"));
    }

    public List<CoverageIssue> uncapturedLegacyOrders() {
        return jdbc.query("""
                SELECT o.farm_id,o.id FROM subscription_orders o
                WHERE o.entitlement_policy_origin='LEGACY_COMPAT' AND NOT EXISTS (
                    SELECT 1 FROM subscription_entitlement_legacy_inventory i CROSS JOIN subscription_entitlement_rollout r
                    WHERE i.source_kind='DISPATCH' AND i.source_order_id=o.id AND i.farm_id=o.farm_id
                        AND i.service_plan_id=o.plan_id AND i.effective_at=o.dispatched_at AND i.effective_at<=r.migration_cutoff)
                """, (rs, row) -> new CoverageIssue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), "UNCAPTURED_LEGACY_ORDER"));
    }

    public List<CoverageIssue> uncapturedLegacyTerms() {
        return jdbc.query("""
                SELECT t.farm_id,t.source_order_id FROM farm_entitlement_terms t
                WHERE t.policy_origin='LEGACY_COMPAT' AND NOT EXISTS (
                    SELECT 1 FROM subscription_entitlement_legacy_inventory i
                    WHERE i.farm_id=t.farm_id AND i.service_plan_id=t.service_plan_id
                    AND ((t.source_order_id IS NOT NULL AND i.source_order_id=t.source_order_id)
                        OR (t.source_order_id IS NULL AND i.source_kind='SUBSCRIPTION' AND i.subscription_id=t.subscription_id
                            AND t.effective_at>=i.effective_at AND t.expires_at<=i.expires_at)))
                """, (rs, row) -> new CoverageIssue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), "UNCAPTURED_LEGACY_TERM"));
    }

    public List<ExplicitSnapshot> inspectExplicitSnapshots() {
        return jdbc.query("""
                SELECT farm_id,source_order_id,policy_snapshot FROM farm_entitlement_terms WHERE policy_origin='EXPLICIT'
                """, (rs, row) -> new ExplicitSnapshot(rs.getObject(1, UUID.class),
                        rs.getObject(2, UUID.class), rs.getString(3)));
    }

    public Long termCount() {
        return jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Long.class);
    }

    public Long dispatchedOrderCount() {
        return jdbc.queryForObject("SELECT count(*) FROM subscription_entitlement_legacy_inventory WHERE source_kind='DISPATCH'", Long.class);
    }

    public record Candidate(UUID farm, UUID plan, UUID subscription, UUID order, Instant start, Instant end) {}

    public record ExplicitSnapshot(UUID farm, UUID order, String policy) {}
}
