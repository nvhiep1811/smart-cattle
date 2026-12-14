package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OwnerPlanTermRepository {
    public static final Duration GRACE = Duration.ofDays(7);
    private final JdbcTemplate jdbc;
    private final EntitlementPolicyCodec codec;
    private final boolean fixedFreeCutoverEnabled;

    @Autowired
    public OwnerPlanTermRepository(
            JdbcTemplate jdbc,
            EntitlementPolicyCodec codec,
            @Value("${app.subscription.fixed-free-cutover.enabled:false}") boolean fixedFreeCutoverEnabled) {
        this.jdbc = jdbc;
        this.codec = codec;
        this.fixedFreeCutoverEnabled = fixedFreeCutoverEnabled;
    }

    public OwnerPlanTermRepository(JdbcTemplate jdbc, EntitlementPolicyCodec codec) {
        this(jdbc, codec, false);
    }

    public record OwnerTerm(UUID id, UUID owner, UUID planId, Integer herdSize, BigDecimal priceVnd,
            Instant effectiveAt, Instant expiresAt, PolicySnapshot snapshot,
            int billingPeriodMonths, long fullPeriodPriceVnd) {
        public OwnerTerm(UUID id, UUID owner, UUID planId, Integer herdSize, BigDecimal priceVnd,
                Instant effectiveAt, Instant expiresAt, PolicySnapshot snapshot) {
            this(id, owner, planId, herdSize, priceVnd, effectiveAt, expiresAt, snapshot,
                    12, priceVnd == null ? 0L : priceVnd.longValue());
        }
    }
    public enum Phase { CURRENT, GRACE, RETURNED_FREE, DEFAULT_FREE }
    public record Access(OwnerTerm term, Phase phase) {}

    /** The caller supplies an owner determined from the authorized account or farm. */
    public Optional<OwnerTerm> effectiveAt(UUID owner, Instant at) {
        if (owner == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return jdbc.query("""
                SELECT id,service_plan_id,herd_size,price_vnd,effective_at,
                       CASE WHEN expires_at IS NOT NULL THEN LEAST(expires_at,converted_at) END AS expires_at,
                       policy_snapshot,policy_revision,billing_period_months,full_period_price_vnd
                FROM owner_plan_terms
                WHERE owner_user_id=? AND tstzrange(effective_at, LEAST(expires_at, converted_at), '[)') @> ?::timestamptz
                """, (rs, row) -> term(rs, owner), owner, Timestamp.from(at)).stream().findFirst();
    }

    public Optional<Access> accessAt(UUID owner, Instant at) {
        var current = effectiveAt(owner, at);
        if (current.isPresent()) {
            OwnerTerm active = current.get();
            // High 01: transparently cut over legacy v3 Free owners to v4 fixed Free when cutover is active.
            if (active.priceVnd().signum() == 0 && active.expiresAt() == null
                    && active.snapshot().policy().schemaVersion() == 3 && usesFixedFreeModel()) {
                return Optional.of(new Access(fixedFree(owner, active.effectiveAt()), Phase.CURRENT));
            }
            return Optional.of(new Access(active, Phase.CURRENT));
        }
        var previous = jdbc.query("""
                SELECT id,service_plan_id,herd_size,price_vnd,effective_at,expires_at,policy_snapshot,policy_revision,
                       billing_period_months,full_period_price_vnd
                FROM owner_plan_terms
                WHERE owner_user_id=? AND price_vnd>0 AND expires_at<=?
                  AND (converted_at IS NULL OR converted_at>=expires_at)
                ORDER BY expires_at DESC LIMIT 1
                """, (row, index) -> term(row, owner), owner, Timestamp.from(at)).stream().findFirst();
        if (previous.isEmpty()) return Optional.of(new Access(free(owner, at), Phase.DEFAULT_FREE));
        OwnerTerm paid = previous.get();
        Instant graceEnd = paid.expiresAt().plus(GRACE);
        if (at.isBefore(graceEnd)) return Optional.of(new Access(paid, Phase.GRACE));
        // Post-grace access reuses the owner's established account coverage. It is never a second signup allocation.
        return Optional.of(new Access(free(owner, graceEnd), Phase.RETURNED_FREE));
    }

    public boolean usesFixedFreeModel() {
        if (fixedFreeCutoverEnabled) return true;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM service_plans
                    WHERE is_default AND status = 'ACTIVE' AND pricing_model = 'FIXED_PERIOD'
                )
                """, Boolean.class));
    }

    private OwnerTerm free(UUID owner, Instant at) {
        if (usesFixedFreeModel()) {
            return fixedFree(owner, at);
        }
        return jdbc.query("""
                SELECT plan_id,cows,revision,policy FROM owner_free_offer
                """, (row, index) -> {
                    UUID plan = row.getObject("plan_id", UUID.class);
                    var snapshot = new PolicySnapshot(plan, row.getLong("revision"), codec.decode(row.getString("policy")));
                    return new OwnerTerm(null, owner, plan, row.getInt("cows"), BigDecimal.ZERO, at, null, snapshot);
                }).stream().findFirst().orElseThrow(() ->
                new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE, "The active default plan requires a valid free formula"));
    }

    private OwnerTerm fixedFree(UUID owner, Instant at) {
        return jdbc.query("""
                SELECT plan_id,revision,policy FROM owner_free_fixed_offer
                """, (row, index) -> {
                    UUID plan = row.getObject("plan_id", UUID.class);
                    var snapshot = new PolicySnapshot(plan, row.getLong("revision"), codec.decode(row.getString("policy")));
                    return new OwnerTerm(null, owner, plan, null, BigDecimal.ZERO, at, null, snapshot);
                }).stream().findFirst().orElseThrow(() ->
                new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE, "The active default plan requires a valid fixed free policy"));
    }

    private OwnerTerm term(ResultSet row, UUID owner) throws SQLException {
        UUID plan = row.getObject("service_plan_id", UUID.class);
        Timestamp expires = row.getTimestamp("expires_at");
        var snapshot = new PolicySnapshot(plan, row.getLong("policy_revision"), codec.decode(row.getString("policy_snapshot")));
        BigDecimal price = row.getBigDecimal("price_vnd");
        Long fullPrice = row.getObject("full_period_price_vnd", Long.class);
        int periodMonths = row.getInt("billing_period_months");
        return new OwnerTerm(row.getObject("id", UUID.class), owner, plan, row.getObject("herd_size", Integer.class),
                price, row.getTimestamp("effective_at").toInstant(),
                expires == null ? null : expires.toInstant(), snapshot,
                periodMonths == 0 ? 12 : periodMonths,
                fullPrice != null ? fullPrice : price.longValue());
    }

    public void insert(OwnerTerm term) {
        insert(term, null);
    }

    public void insertForOrder(OwnerTerm term, UUID order) {
        if (order == null) throw new AppException(ErrorCode.INVALID_INPUT);
        insert(term, order);
    }

    private void insert(OwnerTerm term, UUID order) {
        if (term == null || term.id() == null || term.owner() == null || term.planId() == null
                || term.effectiveAt() == null || term.snapshot() == null
                || !term.planId().equals(term.snapshot().planId())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "The owner term requires a snapshot of its purchased plan");
        }
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,
                    effective_at,expires_at,policy_snapshot,policy_revision,source_order_id,
                    billing_period_months,full_period_price_vnd)
                VALUES (?,?,?,?,?,?,?,?::jsonb,?,?,?,?)
                """, term.id(), term.owner(), term.planId(), term.herdSize(), term.priceVnd(),
                Timestamp.from(term.effectiveAt()), term.expiresAt() == null ? null : Timestamp.from(term.expiresAt()),
                codec.encode(term.snapshot().policy()), term.snapshot().policyRevision(), order,
                term.billingPeriodMonths(), term.fullPeriodPriceVnd());
    }

    public void convertFree(UUID owner, UUID term, Instant at) {
        int updated = jdbc.update("""
                UPDATE owner_plan_terms SET converted_at=?
                WHERE owner_user_id=? AND id=? AND price_vnd=0 AND expires_at IS NULL
                  AND effective_at<=? AND (converted_at IS NULL OR converted_at>?)
                """, Timestamp.from(at), owner, term, Timestamp.from(at), Timestamp.from(at));
        if (updated != 1) throw new AppException(ErrorCode.CONFLICT, "The owner free term changed");
    }
}
