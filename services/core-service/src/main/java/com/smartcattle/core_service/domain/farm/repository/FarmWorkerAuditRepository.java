package com.smartcattle.core_service.domain.farm.repository;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class FarmWorkerAuditRepository {
    private final JdbcTemplate jdbc;

    public void recordMembershipInvitation(UUID farmId, UUID actorId, UUID invitationId, String action) {
        jdbc.update("""
                INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id)
                VALUES (?,?,?,?,'MEMBERSHIP_INVITATION',?)
                """, UUID.randomUUID(), farmId, actorId, action, invitationId);
    }

    public void recordWorkerChange(UUID id, UUID farmId, UUID actorId, UUID membershipId, String action, String detail) {
        jdbc.update("""
                insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
                values (?,?,?,?,'FARM_MEMBERSHIP',?,?)
                """, id, farmId, actorId, action, membershipId, detail);
    }

    public void recordInvitationResend(UUID id, UUID farmId, UUID actorId, UUID membershipId) {
        jdbc.update("""
                INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
                VALUES (?,?,?,'INVITATION_RESEND','FARM_MEMBERSHIP',?,NULL)
                """, id, farmId, actorId, membershipId);
    }

    public void recordInvitationAccept(UUID id, UUID farmId, UUID actorId, UUID membershipId) {
        jdbc.update("""
                INSERT INTO operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail)
                VALUES (?,?,?,'INVITATION_ACCEPT','FARM_MEMBERSHIP',?,NULL)
                """, id, farmId, actorId, membershipId);
    }
}
