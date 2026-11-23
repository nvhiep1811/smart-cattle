package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.domain.farm.dto.ExistingWorkerInvitationDtos.Channel;
import com.smartcattle.core_service.domain.farm.dto.ExistingWorkerInvitationDtos.Outgoing;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class FarmWorkerInvitationRepository {
    private final JdbcTemplate jdbc;

    /** Safe recovery projection for existing-account invitations, not new-account activation capabilities. */
    public List<Outgoing> listOutgoing(UUID farmId, Instant now, int size, long offset) {
        return jdbc.query("""
                SELECT id,channel,expires_at,
                    CASE WHEN status='PENDING' AND expires_at<=? THEN 'EXPIRED' ELSE status END AS public_status
                FROM farm_membership_invitations WHERE farm_id=?
                ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?
                """, (row, number) -> new Outgoing(row.getObject("id", UUID.class),
                Channel.valueOf(row.getString("channel")), row.getString("public_status"),
                row.getTimestamp("expires_at").toInstant()), Timestamp.from(now), farmId, size, offset);
    }

    public long countOutgoing(UUID farmId) {
        return jdbc.queryForObject("SELECT count(*) FROM farm_membership_invitations WHERE farm_id=?", Long.class, farmId);
    }

    public void insert(Invitation invitation) {
        jdbc.update("""
                INSERT INTO farm_worker_invitations(id,farm_id,membership_id,user_id,token_hash,
                    token_expires_at,email_key,status,created_at,updated_at,channel)
                VALUES (?,?,?,?,?,?,?,'PENDING',?,?,?)
                """, invitation.id(), invitation.farmId(), invitation.membershipId(), invitation.userId(),
                invitation.tokenHash(), Timestamp.from(invitation.tokenExpiresAt()), invitation.emailKey(),
                Timestamp.from(invitation.createdAt()), Timestamp.from(invitation.createdAt()), invitation.channel());
    }

    public Invitation lockPendingByTokenHash(String hash) {
        return jdbc.query("""
                SELECT * FROM farm_worker_invitations
                WHERE token_hash=? AND status='PENDING' FOR UPDATE
                """, this::map, hash).stream().findFirst().orElse(null);
    }

    /** Only locate the farm. Acceptance must lock that farm and then reread this token under lock. */
    public Invitation findPendingByTokenHash(String hash) {
        return jdbc.query("""
                SELECT * FROM farm_worker_invitations WHERE token_hash=? AND status='PENDING'
                """, this::map, hash).stream().findFirst().orElse(null);
    }

    public Invitation lockPendingByMembership(UUID farmId, UUID membershipId) {
        return jdbc.query("""
                SELECT * FROM farm_worker_invitations
                WHERE farm_id=? AND membership_id=? AND status='PENDING' FOR UPDATE
                """, this::map, farmId, membershipId).stream().findFirst().orElse(null);
    }

    public List<Invitation> lockExpired(Instant now, int limit) {
        return jdbc.query("""
                SELECT * FROM farm_worker_invitations
                WHERE status='PENDING' AND token_expires_at<=?
                ORDER BY token_expires_at LIMIT ? FOR UPDATE SKIP LOCKED
                """, this::map, Timestamp.from(now), limit);
    }

    public void markAccepted(UUID id, Instant now) {
        jdbc.update("UPDATE farm_worker_invitations SET status='ACCEPTED',updated_at=? WHERE id=? AND status='PENDING'",
                Timestamp.from(now), id);
    }

    public void revoke(UUID id, Instant now) {
        jdbc.update("UPDATE farm_worker_invitations SET status='REVOKED',updated_at=? WHERE id=? AND status='PENDING'",
                Timestamp.from(now), id);
    }

    private Invitation map(ResultSet rs, int row) throws SQLException {
        return new Invitation(rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class),
                rs.getObject("membership_id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getString("token_hash"), rs.getTimestamp("token_expires_at").toInstant(),
                rs.getString("email_key"), rs.getTimestamp("created_at").toInstant(), rs.getString("channel"));
    }

    /** {@code channel} is EMAIL (link in the outbox) or CODE (shown once to the owner as a code / QR). */
    public record Invitation(UUID id, UUID farmId, UUID membershipId, UUID userId, String tokenHash,
                             Instant tokenExpiresAt, String emailKey, Instant createdAt, String channel) {
        @Override public String toString() { return "FarmWorkerInvitation[id=" + id + ", redacted]"; }
    }

    public String findEmployeeCode(UUID membershipId) {
        return jdbc.queryForList("SELECT employee_code FROM farm_worker_profiles WHERE membership_id=?", String.class, membershipId)
                .stream().findFirst().orElse(null);
    }
}
