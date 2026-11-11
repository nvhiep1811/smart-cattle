package com.smartcattle.core_service.domain.auth.repository;

import java.util.UUID;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class MailboxProofRepository {
    private final JdbcTemplate jdbc;

    public void recordOrigin(UUID userId, String source) {
        jdbc.update("INSERT INTO account_provisioning_origins(user_id,source) VALUES (?,?) ON CONFLICT(user_id) DO NOTHING",
                userId, source);
    }

    public boolean workerProvisioned(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM account_provisioning_origins
                    WHERE user_id=? AND source='WORKER_INVITATION')
                """, Boolean.class, userId));
    }

    public boolean selfRegistered(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM account_mailbox_proofs p JOIN users u ON u.id=p.user_id
                    WHERE p.user_id=? AND p.normalized_email=lower(btrim(u.email))
                      AND p.provenance='REGISTRATION' AND u.enabled=true AND u.email_verified=true
                      AND u.platform_role IS NULL)
                """, Boolean.class, userId));
    }

    public boolean verified(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM account_mailbox_proofs p JOIN users u ON u.id=p.user_id
                    WHERE p.user_id=? AND p.normalized_email=lower(btrim(u.email)) AND u.enabled=true)
                """, Boolean.class, userId));
    }

    /** One statement binds proof to the actual current enabled and verified account mailbox. */
    public Optional<String> verifiedEmail(UUID userId) {
        return jdbc.query("""
                SELECT p.normalized_email FROM account_mailbox_proofs p JOIN users u ON u.id=p.user_id
                WHERE p.user_id=? AND p.normalized_email=lower(btrim(u.email))
                  AND u.enabled=true AND u.email_verified=true
                """, (row, index) -> row.getString(1), userId).stream().findFirst();
    }

    public void record(UUID userId, String normalizedEmail, String provenance) {
        int written = jdbc.update("""
                INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance)
                    SELECT id,lower(btrim(email)),? FROM users WHERE id=? AND enabled=true
                        AND lower(btrim(email))=?
                    ON CONFLICT(user_id,normalized_email) DO NOTHING
                """, provenance, userId, normalizedEmail);
        if (written == 0 && !verified(userId)) throw new IllegalStateException("Mailbox identity changed during verification");
    }
}
