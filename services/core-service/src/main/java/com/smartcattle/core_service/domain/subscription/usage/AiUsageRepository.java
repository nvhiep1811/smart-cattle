package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationState;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiPeriod;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiQuota;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AiUsageRepository {
    private final JdbcTemplate jdbc;
    private final EntitlementPolicyCodec codec;

    record Bucket(long used, long reserved) {}
    record Operation(UUID id, UUID farm, UUID actor, String key, AiOperationKind kind, UUID target,
            String fingerprint, AiMeter meter, AiPeriod period, UUID fence, Instant createdAt, Instant deadline,
            AiOperationState state, AiResultRef result, String errorCode) {
        AiAdmissionHandle handle() { return new AiAdmissionHandle(id, farm, actor, meter, period, fence, deadline); }
    }

    void authorize(UUID farm, UUID actor, boolean lock) {
        List<UUID> rows = jdbc.query("""
                SELECT u.id FROM farm_memberships m JOIN users u ON u.id=m.user_id JOIN farms f ON f.id=m.farm_id
                WHERE m.farm_id=? AND u.id=? AND m.status='ACTIVE' AND f.status='ACTIVE'
                  AND u.enabled=true AND u.platform_role IS NULL AND m.farm_role IN ('FARM_OWNER','FIELD_WORKER')
                """ + (lock ? " FOR SHARE OF m,u" : ""), (r, n) -> r.getObject(1, UUID.class), farm, actor);
        if (rows.isEmpty()) throw new AppException(ErrorCode.FORBIDDEN);
    }

    void lockFarm(UUID farm) {
        var rows = jdbc.query("SELECT id FROM farms WHERE id=? FOR UPDATE", (r, n) -> r.getObject(1, UUID.class), farm);
        if (rows.isEmpty()) throw new AppException(ErrorCode.FORBIDDEN);
    }

    Optional<Operation> find(UUID farm, UUID actor, String key, boolean lock) {
        return jdbc.query("SELECT * FROM farm_ai_operations WHERE farm_id=? AND actor_id=? AND request_key=?"
                + (lock ? " FOR UPDATE" : ""), this::operation, farm, actor, key).stream().findFirst();
    }

    /** Reads never create a bucket or lock accounting rows; caller supplies its consistent snapshot. */
    Bucket readBucket(UUID farm, AiMeter meter, AiPeriod period) {
        return jdbc.query("""
                SELECT used,reserved FROM farm_ai_usage_buckets
                WHERE farm_id=? AND meter=? AND period_start=? AND period_end=?
                """, (r, n) -> new Bucket(r.getLong("used"), r.getLong("reserved")),
                farm, meter.name(), ts(period.start()), ts(period.end())).stream().findFirst().orElse(new Bucket(0, 0));
    }

    void lockOwnerBucket(UUID owner, AiMeter meter, AiPeriod period) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null,
                "owner-ai-quota:" + owner + ":" + meter + ":" + period.start());
    }

    Bucket readOwnerBucket(UUID owner, AiMeter meter, AiPeriod period) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(b.used), 0) AS used, COALESCE(SUM(b.reserved), 0) AS reserved
                FROM farm_ai_usage_buckets b
                JOIN farm_memberships m ON m.farm_id=b.farm_id
                WHERE m.user_id=? AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                    AND b.meter=? AND b.period_start=? AND b.period_end=?
                """, (rs, row) -> new Bucket(rs.getLong("used"), rs.getLong("reserved")),
                owner, meter.name(), ts(period.start()), ts(period.end()));
    }

    Optional<Operation> findOwned(UUID farm, UUID actor, UUID id) {
        return jdbc.query("SELECT * FROM farm_ai_operations WHERE id=? AND farm_id=? AND actor_id=?",
                this::operation, id, farm, actor).stream().findFirst();
    }

    boolean readableResult(Operation operation, Instant at) {
        if (operation.result() == null) return false;
        try { validateResult(operation, operation.result()); }
        catch (AppException invalid) {
            if (invalid.getErrorCode() == ErrorCode.CONFLICT) return false;
            throw invalid;
        }
        if (operation.kind() != AiOperationKind.VISION_PREVIEW) return true;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM diagnosis_previews p JOIN cattle c ON c.id=p.cattle_id AND c.farm_id=p.farm_id
                    WHERE p.id=? AND p.farm_id=? AND p.created_by=? AND p.cattle_id=?
                        AND c.deleted_at IS NULL AND c.status='ACTIVE' AND p.storage_state='READY'
                        AND (p.state IN ('PENDING_SAVE','SAVING') AND p.expires_at>?
                            OR p.state='SAVED' AND EXISTS(SELECT 1 FROM diagnosis_records r
                                WHERE r.preview_id=p.id AND r.farm_id=p.farm_id AND r.cattle_id=p.cattle_id)))
                """, Boolean.class, operation.result().resourceId(), operation.farm(), operation.actor(), operation.target(), ts(at)));
    }

    Operation lockOperation(AiAdmissionHandle handle) {
        var rows = jdbc.query("SELECT * FROM farm_ai_operations WHERE id=? AND farm_id=? AND actor_id=? FOR UPDATE",
                this::operation, handle.operationId(), handle.farmId(), handle.actorId());
        Operation stored = rows.stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.CONFLICT));
        if (!stored.fence().equals(handle.fence()) || stored.meter() != handle.meter()
                || !stored.period().equals(handle.period()) || !stored.deadline().equals(handle.deadline())) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        return stored;
    }

    Bucket lockBucket(UUID farm, AiMeter meter, AiPeriod period, boolean create) {
        if (create) jdbc.update("""
                INSERT INTO farm_ai_usage_buckets(farm_id,meter,period_start,period_end) VALUES (?,?,?,?)
                ON CONFLICT (farm_id,meter,period_start) DO NOTHING
                """, farm, meter.name(), ts(period.start()), ts(period.end()));
        return jdbc.query("""
                SELECT used,reserved FROM farm_ai_usage_buckets
                WHERE farm_id=? AND meter=? AND period_start=? AND period_end=? FOR UPDATE
                """, (r, n) -> new Bucket(r.getLong("used"), r.getLong("reserved")),
                farm, meter.name(), ts(period.start()), ts(period.end())).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.SERVICE_UNAVAILABLE));
    }

    Operation reserve(AiRequest request, AiRequestKey key, AiPeriod period, AiQuota quota, Instant now, Instant deadline) {
        UUID id = UUID.randomUUID(); UUID fence = UUID.randomUUID();
        var snapshot = quota.snapshot();
        jdbc.update("""
                INSERT INTO farm_ai_operations(id,farm_id,actor_id,request_key,kind,target_id,fingerprint,meter,
                    period_start,period_end,policy_state,policy_limit,policy_plan_id,policy_revision,policy_snapshot,
                    purchased_coverage_end,state,attempt_fence,created_at,deadline)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,'RESERVED',?,?,?)
                """, id, request.farmId(), request.actorId(), key.value(), request.kind().name(), request.targetId(),
                request.fingerprint(), request.kind().meter().name(), ts(period.start()), ts(period.end()), quota.state().name(),
                quota.limit(), snapshot == null ? null : snapshot.planId(), snapshot == null ? null : snapshot.policyRevision(),
                snapshot == null ? null : codec.encode(snapshot.policy()), ts(quota.purchasedCoverageEnd()), fence, ts(now), ts(deadline));
        changeBucket(request.farmId(), request.kind().meter(), period, 0, 1);
        // PostgreSQL rounds timestamps to microseconds. Issue the proof from the stored row,
        // not from the nanosecond JVM clock, so exact fence/deadline validation remains valid.
        return find(request.farmId(), request.actorId(), key.value(), false)
                .orElseThrow(() -> new AppException(ErrorCode.SERVICE_UNAVAILABLE));
    }

    boolean dispatch(Operation operation, Instant now) {
        return jdbc.update("""
                UPDATE farm_ai_operations SET state='DISPATCHED',dispatched_at=?
                WHERE id=? AND state='RESERVED' AND attempt_fence=? AND deadline>?
                """, ts(now), operation.id(), operation.fence(), ts(now)) == 1;
    }

    void succeed(Operation operation, AiResultRef result, Instant now) {
        requireOne(jdbc.update("""
                UPDATE farm_ai_operations SET state='SUCCEEDED',completed_at=?,result_id=?,result_draft_kind=?,
                    safe_draft_message=?,result_proposal_id=?,error_code=NULL
                WHERE id=? AND attempt_fence=? AND state IN ('DISPATCHED','UNCERTAIN') AND deadline>?
                """, ts(now), result.resourceId(), result.draftKind(), result.safeDraftMessage(), result.proposalId(),
                operation.id(), operation.fence(), ts(now)));
        changeBucket(operation.farm(), operation.meter(), operation.period(), 1, -1);
    }

    void fail(Operation operation, boolean unknown, ErrorCode code, Instant now) {
        if (unknown) {
            // A committed dispatch with unknown evidence must keep its reservation.
            if (operation.state() == AiOperationState.RESERVED) return;
            requireOne(jdbc.update("""
                    UPDATE farm_ai_operations SET state='UNCERTAIN',error_code=?
                    WHERE id=? AND attempt_fence=? AND state IN ('DISPATCHED','UNCERTAIN')
                    """, code.name(), operation.id(), operation.fence()));
        } else {
            requireOne(jdbc.update("""
                    UPDATE farm_ai_operations SET state='FAILED',completed_at=?,error_code=?
                    WHERE id=? AND attempt_fence=? AND state IN ('RESERVED','DISPATCHED','UNCERTAIN')
                    """, ts(now), code.name(), operation.id(), operation.fence()));
            changeBucket(operation.farm(), operation.meter(), operation.period(), 0, -1);
        }
    }

    void validateResult(Operation operation, AiResultRef result) {
        if (result == null || result.kind() != operation.kind() || result.resourceId() == null) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        if (result.kind() == AiOperationKind.AGENT_DRAFT) {
            if (result.draftKind() == null || !List.of("PROPOSAL", "CLARIFICATION", "UNSUPPORTED").contains(result.draftKind())
                    || result.safeDraftMessage() == null || result.safeDraftMessage().isBlank()
                    || result.safeDraftMessage().length() > 2000 || result.safeDraftMessage().indexOf('\0') >= 0
                    || ("PROPOSAL".equals(result.draftKind()) != (result.proposalId() != null))) {
                throw new AppException(ErrorCode.CONFLICT);
            }
        } else if (result.draftKind() != null || result.safeDraftMessage() != null || result.proposalId() != null) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        boolean bound;
        if (result.kind() == AiOperationKind.INTAKE_SCAN) {
            bound = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM intake_line_scans WHERE id=? AND farm_id=? AND taken_by=? AND line_id=?)
                    """, Boolean.class, result.resourceId(), operation.farm(), operation.actor(), operation.target()));
        } else if (result.kind() == AiOperationKind.VISION_PREVIEW) {
            bound = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM diagnosis_previews WHERE id=? AND farm_id=? AND created_by=?
                        AND cattle_id=? AND storage_state='READY' AND state IN ('PENDING_SAVE','SAVING','SAVED'))
                    """, Boolean.class, result.resourceId(), operation.farm(), operation.actor(), operation.target()));
        } else {
            bound = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM agent_messages m JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                        WHERE m.id=? AND m.farm_id=? AND c.created_by=? AND c.id=? AND m.role='ASSISTANT'
                            AND m.reply_kind IS DISTINCT FROM 'FAILURE'
                            AND (?=true OR m.reply_kind IS NOT NULL))
                    """, Boolean.class, result.resourceId(), operation.farm(), operation.actor(), operation.target(),
                    result.kind() == AiOperationKind.AGENT_DRAFT));
            if (bound && result.proposalId() != null) {
                bound = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM agent_action_proposals WHERE id=? AND farm_id=? AND created_by=? AND conversation_id=?)
                        """, Boolean.class, result.proposalId(), operation.farm(), operation.actor(), operation.target()));
            }
        }
        if (!bound) throw new AppException(ErrorCode.CONFLICT);
    }

    /** Separate limited branches avoid an unexpired request hiding due work. No locking during discovery. */
    List<Operation> recoveryCandidates(Instant now, int limit) {
        return jdbc.query("""
                SELECT * FROM (
                    (SELECT o.* FROM farm_ai_operations o
                     WHERE o.state IN ('RESERVED','DISPATCHED','UNCERTAIN') AND o.deadline<=?
                     ORDER BY o.deadline,o.id LIMIT ?)
                    UNION
                    (SELECT o.* FROM farm_ai_operations o JOIN diagnosis_previews p
                         ON p.id=o.id AND p.farm_id=o.farm_id AND p.created_by=o.actor_id AND p.cattle_id=o.target_id
                     WHERE o.kind='VISION_PREVIEW' AND o.state IN ('DISPATCHED','UNCERTAIN')
                         AND p.storage_state='READY' AND (p.state IN ('PENDING_SAVE','SAVING') AND p.expires_at>?
                             OR p.state='SAVED')
                     ORDER BY o.deadline,o.id LIMIT ?)
                ) candidates ORDER BY deadline,id LIMIT ?
                """, this::operation, ts(now), limit, ts(now), limit, limit);
    }

    List<Operation> retentionCandidates(Instant cutoff, int limit) {
        return jdbc.query("""
                SELECT * FROM farm_ai_operations WHERE state IN ('SUCCEEDED','FAILED','ABANDONED')
                    AND period_end<=? ORDER BY period_end,id LIMIT ?
                """, this::operation, ts(cutoff), limit);
    }

    boolean tryLockRecoveryFarm(UUID farm) {
        return !jdbc.query("SELECT id FROM farms WHERE id=? FOR UPDATE SKIP LOCKED",
                (r, n) -> r.getObject(1, UUID.class), farm).isEmpty();
    }

    /** Existing usable evidence is already durable; recovery never creates business results. */
    void reconcileSuccess(Operation operation, AiResultRef result, Instant now) {
        validateResult(operation, result);
        requireOne(jdbc.update("""
                UPDATE farm_ai_operations SET state='SUCCEEDED',completed_at=?,result_id=?,result_draft_kind=?,
                    safe_draft_message=?,result_proposal_id=?,error_code=NULL
                WHERE id=? AND attempt_fence=? AND state IN ('DISPATCHED','UNCERTAIN')
                """, ts(now), result.resourceId(), result.draftKind(), result.safeDraftMessage(), result.proposalId(),
                operation.id(), operation.fence()));
        changeBucket(operation.farm(), operation.meter(), operation.period(), 1, -1);
    }

    void expire(Operation operation, Instant now) {
        String terminal = operation.state() == AiOperationState.RESERVED ? "FAILED" : "ABANDONED";
        requireOne(jdbc.update("""
                UPDATE farm_ai_operations SET state=?,completed_at=?,error_code='AI_REQUEST_EXPIRED'
                WHERE id=? AND attempt_fence=? AND state IN ('RESERVED','DISPATCHED','UNCERTAIN') AND deadline<=?
                """, terminal, ts(now), operation.id(), operation.fence(), ts(now)));
        changeBucket(operation.farm(), operation.meter(), operation.period(), 0, -1);
    }

    boolean purgeTerminal(Operation operation, Instant cutoff) {
        return jdbc.update("""
                DELETE FROM farm_ai_operations WHERE id=? AND farm_id=? AND actor_id=? AND attempt_fence=?
                    AND state IN ('SUCCEEDED','FAILED','ABANDONED') AND period_end<=?
                """, operation.id(), operation.farm(), operation.actor(), operation.fence(), ts(cutoff)) == 1;
    }

    private void changeBucket(UUID farm, AiMeter meter, AiPeriod period, long usedDelta, long reservedDelta) {
        requireOne(jdbc.update("""
                UPDATE farm_ai_usage_buckets SET used=used+?,reserved=reserved+?
                WHERE farm_id=? AND meter=? AND period_start=? AND reserved+?>=0
                """, usedDelta, reservedDelta, farm, meter.name(), ts(period.start()), reservedDelta));
    }

    private void requireOne(int count) {
        if (count != 1) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
    }

    private Operation operation(ResultSet row, int number) throws SQLException {
        AiOperationKind kind = AiOperationKind.valueOf(row.getString("kind"));
        UUID resultId = row.getObject("result_id", UUID.class);
        AiResultRef result = resultId == null ? null : new AiResultRef(kind, resultId,
                row.getString("result_draft_kind"), row.getString("safe_draft_message"), row.getObject("result_proposal_id", UUID.class));
        return new Operation(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getObject("actor_id", UUID.class), row.getString("request_key"), kind, row.getObject("target_id", UUID.class),
                row.getString("fingerprint"), AiMeter.valueOf(row.getString("meter")),
                new AiPeriod(row.getTimestamp("period_start").toInstant(), row.getTimestamp("period_end").toInstant()),
                row.getObject("attempt_fence", UUID.class), row.getTimestamp("created_at").toInstant(), row.getTimestamp("deadline").toInstant(),
                AiOperationState.valueOf(row.getString("state")), result, row.getString("error_code"));
    }

    private static Timestamp ts(Instant value) { return value == null ? null : Timestamp.from(value); }
}
