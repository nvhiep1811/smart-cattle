package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class VaccinationSessionAccess {
    private final CattleCommandGuard guard;
    private final TenantContext tenant;
    private final JdbcTemplate jdbc;
    public UUID require(SessionView session) {
        UUID actor=requireMember(session.farmId());
        if(!owner() && !Objects.equals(session.assignedMembershipId(),tenant.getMembershipId()) && !reviewer(session.farmId(),session.id(),actor))
            throw new OperationsNotFoundException();
        return actor;
    }
    public UUID requireMember(UUID farm) {
        UUID actor=guard.authorize(farm,false);
        // The request/JPA snapshot may precede a farm-lock wait. It is not current authorization.
        boolean liveMember=Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
                 WHERE m.farm_id=? AND m.id=? AND m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE'
                 AND u.enabled=true AND u.email_verified=true AND u.platform_role IS NULL)
                """,Boolean.class,farm,tenant.getMembershipId(),actor));
        if(!liveMember) throw new OperationsNotFoundException();
        return actor;
    }
    public UUID requireOwner(UUID farm) {
        UUID actor=requireMember(farm);
        if(!owner())throw new AppException(ErrorCode.FORBIDDEN);
        return actor;
    }
    public UUID requirePerformer(SessionView session) {
        UUID actor=require(session);
        if(!performer(session))throw new AppException(ErrorCode.FORBIDDEN);
        return actor;
    }
    public boolean owner() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN users u ON u.id=m.user_id
                 WHERE m.farm_id=? AND m.id=? AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                 AND u.enabled=true AND u.email_verified=true AND u.platform_role IS NULL)
                """,Boolean.class,tenant.getFarmId(),tenant.getMembershipId()));
    }
    public boolean performer(SessionView session) {return owner() || Objects.equals(session.assignedMembershipId(),tenant.getMembershipId());}
    public boolean reviewer(UUID farm,UUID session,UUID actor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM vaccination_session_reviewers r JOIN farm_memberships m ON m.id=r.membership_id AND m.farm_id=r.farm_id
                 JOIN users u ON u.id=m.user_id WHERE r.farm_id=? AND r.session_id=? AND m.user_id=?
                 AND m.status='ACTIVE' AND u.enabled=true AND u.email_verified=true AND u.platform_role IS NULL)
                """,Boolean.class,farm,session,actor));
    }
    public boolean independent(UUID farm,UUID record,UUID actor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM vaccination_records WHERE farm_id=? AND id=? AND created_by<>?)",Boolean.class,farm,record,actor));
    }
}
