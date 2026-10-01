package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PlanPolicyView;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyUpdate;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Repository
@RequiredArgsConstructor
public class PlanPolicyRepository {
    private final JdbcTemplate jdbc;
    private final EntitlementPolicyCodec codec;
    private final JsonMapper json;

    public PlanPolicyView get(UUID id) { return read(id, false); }

    @Transactional(propagation = Propagation.MANDATORY)
    public PolicySnapshot requireSnapshot(UUID id) {
        PlanPolicyView view = read(id, true);
        if (view.state() != PolicyState.EXPLICIT || view.policy().schemaVersion() != 2) {
            throw new AppException(ErrorCode.CONFLICT, "A new offer requires an explicit schema-2 entitlement policy");
        }
        return new PolicySnapshot(view.planId(), view.policyRevision(), view.policy());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public PlanPolicyView update(UUID id, PolicyUpdate request, UUID actor) {
        PlanPolicyView before = read(id, true);
        if (before.planVersion() != request.expectedVersion()) {
            throw new AppException(ErrorCode.CONFLICT, "Service plan was changed by another administrator");
        }
        String policy = codec.encode(request.policy());
        int changed = jdbc.update("""
                UPDATE service_plans SET entitlement_policy=?::jsonb,
                    entitlement_policy_revision=entitlement_policy_revision+1,version=version+1
                WHERE id=? AND version=?
                """, policy, id, request.expectedVersion());
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT);
        PlanPolicyView after = read(id, false);
        jdbc.update("""
                INSERT INTO service_plan_audit_logs(id,plan_id,actor_id,action,detail)
                VALUES (?,?,?,'UPDATE_POLICY',?::jsonb)
                """, UUID.randomUUID(), id, actor, json.writeValueAsString(Map.of("before", before, "after", after)));
        return after;
    }

    private PlanPolicyView read(UUID id, boolean lock) {
        String sql = "SELECT id,version,entitlement_policy_revision,entitlement_policy FROM service_plans WHERE id=?"
                + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, (rs, row) -> {
            String policy = rs.getString("entitlement_policy");
            return new PlanPolicyView(rs.getObject("id", UUID.class), rs.getLong("version"),
                    rs.getLong("entitlement_policy_revision"), policy == null ? PolicyState.UNCONFIGURED : PolicyState.EXPLICIT,
                    policy == null ? null : codec.decode(policy));
        }, id).stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.SERVICE_PLAN_NOT_FOUND));
    }
}
