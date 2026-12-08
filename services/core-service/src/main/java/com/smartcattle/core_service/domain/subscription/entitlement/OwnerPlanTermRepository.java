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
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OwnerPlanTermRepository {
    public static final Duration GRACE = Duration.ofDays(7);
    private final JdbcTemplate jdbc;
    private final EntitlementPolicyCodec codec;

    public record OwnerTerm(UUID id, UUID owner, UUID planId, int herdSize, BigDecimal priceVnd,
            Instant effectiveAt, Instant expiresAt, PolicySnapshot snapshot) {}
    public enum Phase { CURRENT, GRACE, RETURNED_FREE, DEFAULT_FREE }
    public record Access(OwnerTerm term, Phase phase) {}

    /** The caller supplies an owner determined from the authorized account or farm. */
    public Optional<OwnerTerm> effectiveAt(UUID owner, Instant at) {
        if (owner == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return jdbc.query("""
                SELECT id,service_plan_id,herd_size,price_vnd,effective_at,
                       CASE WHEN expires_at IS NOT NULL THEN LEAST(expires_at,converted_at) END AS expires_at,
                       policy_snapshot,policy_revision
                FROM owner_plan_terms
                WHERE owner_user_id=? AND tstzrange(effective_at, LEAST(expires_at, converted_at), '[)') @> ?::timestamptz
                """, (rs, row) -> term(rs, owner), owner, Timestamp.from(at)).stream().findFirst();
    }

    public Optional<Access> accessAt(UUID owner, Instant at) {
        var current = effectiveAt(owner, at);
        if (current.isPresent()) return current.map(term -> new Access(term, Phase.CURRENT));
        var previous = jdbc.query("""
                SELECT id,service_plan_id,herd_size,price_vnd,effective_at,expires_at,policy_snapshot,policy_revision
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

    private OwnerTerm free(UUID owner, Instant at) {
        return jdbc.query("""
                SELECT plan_id,cows,revision,policy FROM owner_free_offer
                """, (row, index) -> {
                    UUID plan = row.getObject("plan_id", UUID.class);
                    var snapshot = new PolicySnapshot(plan, row.getLong("revision"), codec.decode(row.getString("policy")));
                    return new OwnerTerm(null, owner, plan, row.getInt("cows"), BigDecimal.ZERO, at, null, snapshot);
                }).stream().findFirst().orElseThrow(() ->
                new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE, "The active default plan requires a valid free formula"));
    }

    private OwnerTerm term(ResultSet row, UUID owner) throws SQLException {
        UUID plan = row.getObject("service_plan_id", UUID.class);
        Timestamp expires = row.getTimestamp("expires_at");
        var snapshot = new PolicySnapshot(plan, row.getLong("policy_revision"), codec.decode(row.getString("policy_snapshot")));
        return new OwnerTerm(row.getObject("id", UUID.class), owner, plan, row.getInt("herd_size"),
                row.getBigDecimal("price_vnd"), row.getTimestamp("effective_at").toInstant(),
                expires == null ? null : expires.toInstant(), snapshot);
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
                    effective_at,expires_at,policy_snapshot,policy_revision,source_order_id)
                VALUES (?,?,?,?,?,?,?,?::jsonb,?,?)
                """, term.id(), term.owner(), term.planId(), term.herdSize(), term.priceVnd(),
                Timestamp.from(term.effectiveAt()), term.expiresAt() == null ? null : Timestamp.from(term.expiresAt()),
                codec.encode(term.snapshot().policy()), term.snapshot().policyRevision(), order);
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
