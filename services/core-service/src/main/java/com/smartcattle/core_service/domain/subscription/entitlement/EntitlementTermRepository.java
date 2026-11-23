package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Paid intervals are written under the same farm lock as subscription mutations. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class EntitlementTermRepository {
    private final JdbcTemplate jdbc;
    private final EntitlementPolicyCodec codec;

    public void append(UUID farm, UUID subscription, UUID order, PolicySnapshot policy, Instant start, Instant end) {
        if (farm == null || order == null || policy == null || policy.planId() == null
                || policy.policyRevision() <= 0 || start == null || end == null || !end.isAfter(start)) {
            throw new AppException(ErrorCode.CONFLICT, "Invalid purchased policy interval");
        }
        codec.validate(policy.policy());
        lockFarm(farm);
        var existing = jdbc.query("""
                SELECT farm_id,service_plan_id,subscription_id,effective_at,expires_at,policy_snapshot,policy_revision
                FROM farm_entitlement_terms WHERE source_order_id=?
                """, (rs, row) -> new Existing(rs.getObject("farm_id", UUID.class),
                rs.getObject("subscription_id", UUID.class), rs.getTimestamp("effective_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(), rs.getString("policy_snapshot") == null ? null
                    : new PolicySnapshot(rs.getObject("service_plan_id", UUID.class), rs.getLong("policy_revision"),
                        codec.decode(rs.getString("policy_snapshot")))), order).stream().findFirst();
        if (existing.isPresent()) {
            Existing term = existing.get();
            if (!farm.equals(term.farm()) || !Objects.equals(subscription, term.subscription())
                    || !start.equals(term.start()) || !end.equals(term.end()) || !policy.equals(term.policy())) {
                throw new AppException(ErrorCode.CONFLICT, "Purchased policy replay does not match its recorded interval");
            }
            return;
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_entitlement_terms
                    WHERE farm_id=? AND effective_at<? AND LEAST(expires_at,COALESCE(converted_at,expires_at))>?)
                """, Boolean.class, farm, Timestamp.from(end), Timestamp.from(start)))) {
            throw new AppException(ErrorCode.CONFLICT, "Purchased policy intervals overlap");
        }
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,source_order_id,
                    effective_at,expires_at,policy_snapshot,policy_revision,policy_origin)
                VALUES (?,?,?,?,?,?,?,?::jsonb,?,'EXPLICIT')
                """, UUID.randomUUID(), farm, policy.planId(), subscription, order, Timestamp.from(start),
                Timestamp.from(end), codec.encode(policy.policy()), policy.policyRevision());
    }

    public void shiftScheduled(UUID farm, Duration extension) {
        if (extension == null || extension.isNegative() || extension.isZero()) {
            throw new AppException(ErrorCode.CONFLICT, "Invalid purchased coverage extension");
        }
        lockFarm(farm);
        var scheduled = jdbc.query("""
                SELECT t.id,t.effective_at,t.expires_at FROM farm_entitlement_terms t
                JOIN farm_subscription_changes c ON c.farm_id=t.farm_id AND c.source_order_id=t.source_order_id
                WHERE t.farm_id=? AND c.status='SCHEDULED' AND t.converted_at IS NULL FOR UPDATE OF t
                """, (rs, row) -> new Scheduled(rs.getObject("id", UUID.class),
                rs.getTimestamp("effective_at").toInstant(), rs.getTimestamp("expires_at").toInstant()), farm);
        for (Scheduled term : scheduled) {
            jdbc.update("UPDATE farm_entitlement_terms SET effective_at=?,expires_at=? WHERE id=? AND farm_id=?",
                    Timestamp.from(term.start().plus(extension)), Timestamp.from(term.end().plus(extension)), term.id(), farm);
        }
    }

    public void appendLegacy(UUID farm, UUID subscription, UUID order, UUID plan, Instant start, Instant end) {
        if (farm == null || order == null || plan == null || start == null || end == null || !end.isAfter(start)) {
            throw new AppException(ErrorCode.CONFLICT, "Invalid legacy purchased interval");
        }
        lockFarm(farm);
        boolean captured = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM subscription_orders o
                    JOIN subscription_entitlement_legacy_inventory i ON i.source_order_id=o.id AND i.source_kind='DISPATCH'
                    CROSS JOIN subscription_entitlement_rollout r
                    WHERE o.id=? AND o.farm_id=? AND o.plan_id=? AND o.entitlement_policy_origin='LEGACY_COMPAT'
                        AND i.farm_id=o.farm_id AND i.service_plan_id=o.plan_id
                        AND i.effective_at=o.dispatched_at AND i.effective_at<=r.migration_cutoff)
                """, Boolean.class, order, farm, plan));
        if (!captured) throw new AppException(ErrorCode.CONFLICT, "Legacy payment dispatch was not captured before rollout");
        var existing = jdbc.query("""
                SELECT farm_id,service_plan_id,subscription_id,effective_at,expires_at,policy_origin
                FROM farm_entitlement_terms WHERE source_order_id=?
                """, (rs, row) -> farm.equals(rs.getObject("farm_id", UUID.class))
                    && plan.equals(rs.getObject("service_plan_id", UUID.class))
                    && Objects.equals(subscription, rs.getObject("subscription_id", UUID.class))
                    && start.equals(rs.getTimestamp("effective_at").toInstant())
                    && end.equals(rs.getTimestamp("expires_at").toInstant())
                    && "LEGACY_COMPAT".equals(rs.getString("policy_origin")), order);
        if (!existing.isEmpty()) {
            if (!existing.getFirst()) throw new AppException(ErrorCode.CONFLICT, "Legacy purchased interval replay does not match");
            return;
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_entitlement_terms WHERE farm_id=? AND effective_at<?
                    AND LEAST(expires_at,COALESCE(converted_at,expires_at))>?)
                """, Boolean.class, farm, Timestamp.from(end), Timestamp.from(start)))) {
            throw new AppException(ErrorCode.CONFLICT, "Purchased policy intervals overlap");
        }
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,source_order_id,
                    effective_at,expires_at,policy_origin) VALUES (?,?,?,?,?,?,?,'LEGACY_COMPAT')
                """, UUID.randomUUID(), farm, plan, subscription, order, Timestamp.from(start), Timestamp.from(end));
    }

    private void lockFarm(UUID farm) {
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
    }

    private record Existing(UUID farm, UUID subscription, Instant start, Instant end, PolicySnapshot policy) {}
    private record Scheduled(UUID id, Instant start, Instant end) {}
}
