package com.smartcattle.core_service.domain.notifications.installation;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.notifications.api.PushInstallations.Reference;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Installation;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Platform;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.State;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class NotificationInstallationRepository {
    private final JdbcTemplate jdbc;
    record Binding(Installation installation, UUID userId, long tokenVersion, long authenticationGeneration,
            byte[] secretHash, byte[] fingerprint, byte[] ciphertext, Instant createdAt) {
        @Override public String toString() { return "Binding[redacted]"; }
    }
    private static final RowMapper<Binding> MAPPER = (r, index) -> new Binding(new Installation(r.getObject("id", UUID.class),
            r.getLong("binding_generation"), r.getObject("project_id", UUID.class), r.getString("environment"),
            Platform.valueOf(r.getString("platform")), r.getString("locale"), State.valueOf(r.getString("state")),
            r.getTimestamp("updated_at").toInstant()), r.getObject("user_id", UUID.class), r.getLong("user_token_version"),
            r.getLong("authentication_generation"), r.getBytes("secret_hash"), r.getBytes("token_fingerprint"),
            r.getBytes("token_ciphertext"), r.getTimestamp("created_at").toInstant());

    Optional<Binding> lock(UUID id) { return jdbc.query("SELECT * FROM notification_installations WHERE id=? FOR UPDATE", MAPPER, id).stream().findFirst(); }
    record OriginReviewCandidate(UUID id, UUID userId) { }
    List<OriginReviewCandidate> originReviewCandidates(Instant now, int limit) {
        return jdbc.query("""
                SELECT i.id,i.user_id FROM notification_installations i JOIN users u ON u.id=i.user_id
                WHERE i.state='ACTIVE' AND i.binding_generation<9223372036854775807
                  AND (u.enabled=false OR u.token_version<>i.user_token_version
                      OR i.origin_checked_at<=?::timestamptz-INTERVAL '5 minutes')
                ORDER BY CASE WHEN u.enabled=false OR u.token_version<>i.user_token_version THEN 0 ELSE 1 END,
                    i.origin_checked_at,i.id LIMIT ?
                """, (r, n) -> new OriginReviewCandidate(r.getObject("id", UUID.class), r.getObject("user_id", UUID.class)), Timestamp.from(now), limit);
    }
    void markOriginReviewed(UUID id, Instant at) {
        jdbc.update("UPDATE notification_installations SET origin_checked_at=? WHERE id=?", Timestamp.from(at), id);
    }
    record Candidate(Reference reference, long authenticationGeneration) { }
    List<Candidate> candidates(UUID user, long version, Long cutoff, UUID project, String environment) {
        return jdbc.query("""
                SELECT i.id,i.user_id,i.binding_generation,i.token_fingerprint,i.authentication_generation
                FROM notification_installations i JOIN users u ON u.id=i.user_id
                WHERE i.user_id=? AND i.user_token_version=? AND i.project_id=? AND i.environment=? AND i.state='ACTIVE'
                  AND u.enabled=true AND u.token_version=i.user_token_version
                  AND (?::bigint IS NULL OR i.authentication_generation>?) ORDER BY i.id
                """, (r, n) -> new Candidate(new Reference(r.getObject("id", UUID.class), r.getObject("user_id", UUID.class),
                        r.getLong("binding_generation"), r.getBytes("token_fingerprint")), r.getLong("authentication_generation")), user, version, project, environment, cutoff, cutoff);
    }
    boolean currentAccountVersion(UUID user, long version) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND enabled=true AND token_version=?)", Boolean.class, user, version));
    }
    void insert(Binding b) {
        var i = b.installation();
        int inserted = jdbc.update("""
                INSERT INTO notification_installations(id,user_id,project_id,environment,platform,locale,binding_generation,
                    user_token_version,authentication_generation,state,secret_hash,token_fingerprint,token_ciphertext,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """, i.id(), b.userId(), i.projectId(), i.environment(), i.platform().name(), i.locale(), i.generation(),
                b.tokenVersion(), b.authenticationGeneration(), i.state().name(), b.secretHash(), b.fingerprint(), b.ciphertext(),
                Timestamp.from(b.createdAt()), Timestamp.from(i.updatedAt()));
        if (inserted != 1) throw new AppException(ErrorCode.CONFLICT);
    }
    void update(Binding b, long expectedGeneration) {
        var i = b.installation();
        try {
            int changed = jdbc.update("""
                    UPDATE notification_installations SET user_id=?,locale=?,binding_generation=?,user_token_version=?,
                        authentication_generation=?,state=?,secret_hash=?,token_fingerprint=?,token_ciphertext=?,updated_at=?
                    WHERE id=? AND binding_generation=?
                    """, b.userId(), i.locale(), i.generation(), b.tokenVersion(), b.authenticationGeneration(), i.state().name(),
                    b.secretHash(), b.fingerprint(), b.ciphertext(), Timestamp.from(i.updatedAt()), i.id(), expectedGeneration);
            if (changed != 1) throw new AppException(ErrorCode.CONFLICT);
        } catch (DataIntegrityViolationException collision) {
            // Never attach the SQL exception: its detail can contain destination material.
            throw new AppException(ErrorCode.CONFLICT);
        }
    }
    void audit(Binding b, UUID actor, String action) {
        jdbc.update("INSERT INTO notification_installation_audit(installation_id,binding_generation,actor_user_id,action,created_at) VALUES (?,?,?,?,?)",
                b.installation().id(), b.installation().generation(), actor, action, Timestamp.from(b.installation().updatedAt()));
    }
}
