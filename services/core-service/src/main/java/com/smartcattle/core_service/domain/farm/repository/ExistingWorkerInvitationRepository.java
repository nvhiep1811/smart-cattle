package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.dto.ExistingWorkerInvitationDtos.Channel;
import com.smartcattle.core_service.domain.farm.dto.ExistingWorkerInvitationDtos.Intent;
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

@Repository @RequiredArgsConstructor
public class ExistingWorkerInvitationRepository {
    private final JdbcTemplate jdbc;
    private static final String VALID_ISSUER = """
            EXISTS(SELECT 1 FROM farm_memberships m JOIN users u ON u.id=m.user_id
                WHERE m.id=i.inviter_membership_id AND m.farm_id=i.farm_id AND m.user_id=i.inviter_user_id
                  AND m.status='ACTIVE' AND m.farm_role='FARM_OWNER' AND m.version=i.inviter_membership_version
                  AND u.enabled=true AND u.email_verified=true AND u.platform_role IS NULL
                  AND u.token_version=i.inviter_token_version
                  AND (m.required_after_authentication_generation IS NULL
                    OR i.inviter_authentication_generation>m.required_after_authentication_generation))
            """;

    public record Issuer(UUID membershipId, long version, String farmName) { }
    public record InboxRow(Invitation invitation, String farmName) { }
    public record Invitation(UUID id, UUID farmId, UUID inviterId, UUID inviterMembershipId,
                             long inviterTokenVersion, long inviterGeneration, long inviterMembershipVersion,
                             UUID targetId, String targetEmail, Channel channel, Intent intent,
                             UUID rehireMembershipId, Long expectedVersion, String reason, String employmentJson,
                             String tokenHash, String emailKey, Instant expiresAt, String status,
                             UUID acceptedMembershipId, String requestKey, String requestHash, Instant createdAt) {
        @Override public String toString() { return "MembershipInvitation[id=" + id + ", redacted]"; }
    }

    public Issuer issuer(UUID farm, UUID actor) {
        return jdbc.query("""
                SELECT m.id,m.version,f.name FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND m.farm_role='FARM_OWNER' AND f.status='ACTIVE'
                """, (r, n) -> new Issuer(r.getObject("id", UUID.class), r.getLong("version"), r.getString("name")), farm, actor)
                .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public String lockActiveFarm(UUID farm) {
        return jdbc.query("SELECT name FROM farms WHERE id=? AND status='ACTIVE' FOR UPDATE",
                (r, n) -> r.getString(1), farm).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public Optional<Invitation> receipt(UUID farm, UUID actor, String key) {
        return jdbc.query("SELECT * FROM farm_membership_invitations WHERE farm_id=? AND inviter_user_id=? AND request_key=?",
                this::map, farm, actor, key).stream().findFirst();
    }

    public Optional<Invitation> locate(String hash) {
        return jdbc.query("SELECT * FROM farm_membership_invitations WHERE token_hash=?", this::map, hash).stream().findFirst();
    }

    public Optional<Invitation> find(UUID id) {
        return jdbc.query("SELECT * FROM farm_membership_invitations WHERE id=?", this::map, id).stream().findFirst();
    }

    public void lockFarmForRelease(UUID farm) {
        if (jdbc.queryForList("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm).isEmpty())
            throw new AppException(ErrorCode.FORBIDDEN);
    }

    public Optional<Invitation> lock(UUID id) {
        return jdbc.query("SELECT * FROM farm_membership_invitations WHERE id=? FOR UPDATE", this::map, id).stream().findFirst();
    }

    public boolean validIssuer(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM farm_membership_invitations i WHERE i.id=? AND "
                + VALID_ISSUER + ")", Boolean.class, id));
    }

    public boolean pendingTarget(UUID farm, UUID target, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_membership_invitations
                    WHERE farm_id=? AND target_user_id=? AND status='PENDING' AND expires_at>?)
                """, Boolean.class, farm, target, Timestamp.from(now)));
    }

    public List<String> expireTarget(UUID farm, UUID target, Instant now) {
        return jdbc.query("""
                UPDATE farm_membership_invitations SET status='EXPIRED',updated_at=?
                WHERE farm_id=? AND target_user_id=? AND status='PENDING' AND expires_at<=? RETURNING email_key
                """, (r, n) -> r.getString(1), Timestamp.from(now), farm, target, Timestamp.from(now));
    }

    public List<InboxRow> inbox(UUID target, Instant now) {
        return jdbc.query("""
                SELECT i.*,f.name AS farm_name FROM farm_membership_invitations i JOIN farms f ON f.id=i.farm_id
                WHERE i.target_user_id=? AND i.status='PENDING' AND i.expires_at>? AND f.status='ACTIVE' AND
                """ + VALID_ISSUER + " ORDER BY i.created_at DESC,i.id LIMIT 100",
                (r, n) -> new InboxRow(map(r, n), r.getString("farm_name")), target, Timestamp.from(now));
    }

    public void insert(Invitation i) {
        jdbc.update("""
                INSERT INTO farm_membership_invitations(id,farm_id,inviter_user_id,inviter_membership_id,
                    inviter_token_version,inviter_authentication_generation,inviter_membership_version,
                    target_user_id,target_email,channel,intent,rehire_membership_id,expected_membership_version,
                    reason,employment_details,token_hash,email_key,expires_at,status,request_key,request_hash,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,?,'PENDING',?,?,?,?)
                """, i.id(), i.farmId(), i.inviterId(), i.inviterMembershipId(), i.inviterTokenVersion(), i.inviterGeneration(),
                i.inviterMembershipVersion(), i.targetId(), i.targetEmail(), i.channel().name(), i.intent().name(),
                i.rehireMembershipId(), i.expectedVersion(), i.reason(), i.employmentJson(), i.tokenHash(), i.emailKey(),
                Timestamp.from(i.expiresAt()), i.requestKey(), i.requestHash(), Timestamp.from(i.createdAt()), Timestamp.from(i.createdAt()));
    }

    public void accept(UUID id, UUID membership, Instant at) {
        int updated = jdbc.update("""
                UPDATE farm_membership_invitations SET status='ACCEPTED',accepted_membership_id=?,updated_at=?
                WHERE id=? AND status='PENDING'
                """, membership, Timestamp.from(at), id);
        if (updated != 1) throw new AppException(ErrorCode.CONFLICT);
    }

    public boolean terminate(UUID id, String state, Instant at) {
        if (!List.of("REVOKED", "EXPIRED", "DECLINED").contains(state)) throw new IllegalArgumentException("Invalid terminal state");
        return jdbc.update("UPDATE farm_membership_invitations SET status=?,updated_at=? WHERE id=? AND status='PENDING'",
                state, Timestamp.from(at), id) == 1;
    }

    public List<Invitation> lockExpired(Instant at) {
        return jdbc.query("""
                SELECT * FROM farm_membership_invitations WHERE status='PENDING' AND expires_at<=?
                ORDER BY expires_at,id LIMIT 100 FOR UPDATE SKIP LOCKED
                """, this::map, Timestamp.from(at));
    }

    private Invitation map(ResultSet r, int row) throws SQLException {
        return new Invitation(r.getObject("id", UUID.class), r.getObject("farm_id", UUID.class),
                r.getObject("inviter_user_id", UUID.class), r.getObject("inviter_membership_id", UUID.class),
                r.getLong("inviter_token_version"), r.getLong("inviter_authentication_generation"), r.getLong("inviter_membership_version"),
                r.getObject("target_user_id", UUID.class), r.getString("target_email"), Channel.valueOf(r.getString("channel")),
                Intent.valueOf(r.getString("intent")), r.getObject("rehire_membership_id", UUID.class),
                r.getObject("expected_membership_version", Long.class), r.getString("reason"), r.getString("employment_details"),
                r.getString("token_hash"), r.getString("email_key"), r.getTimestamp("expires_at").toInstant(), r.getString("status"),
                r.getObject("accepted_membership_id", UUID.class), r.getString("request_key"), r.getString("request_hash"),
                r.getTimestamp("created_at").toInstant());
    }
}
