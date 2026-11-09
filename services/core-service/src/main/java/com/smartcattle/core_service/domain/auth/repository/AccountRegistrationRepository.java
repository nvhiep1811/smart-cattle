package com.smartcattle.core_service.domain.auth.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AccountRegistrationRepository {
    private final JdbcTemplate jdbc;

    public record Draft(UUID id, String username, String email, String passwordHash, String displayName,
                        String tokenHash, Instant tokenExpiresAt, Instant expiresAt, String emailKey, Instant createdAt) {
        @Override public String toString() { return "AccountRegistrationDraft[id=" + id + ",redacted]"; }
    }

    public boolean insert(Draft draft) {
        return jdbc.update("""
                INSERT INTO account_registration_drafts(id,username,email,password_hash,display_name,token_hash,
                    token_expires_at,expires_at,email_key,created_at) VALUES (?,?,?,?,?,?,?,?,?,?)
                    ON CONFLICT DO NOTHING
                """, draft.id(), draft.username(), draft.email(), draft.passwordHash(), draft.displayName(), draft.tokenHash(),
                Timestamp.from(draft.tokenExpiresAt()), Timestamp.from(draft.expiresAt()), draft.emailKey(),
                Timestamp.from(draft.createdAt())) == 1;
    }

    public Optional<Draft> lockByTokenHash(String hash) { return find("token_hash", hash); }
    public Optional<Draft> lockByEmail(String email) { return find("email", email); }

    private Optional<Draft> find(String column, String value) {
        if (!List.of("token_hash", "email").contains(column)) throw new IllegalArgumentException("Unsupported draft lookup");
        return jdbc.query("SELECT * FROM account_registration_drafts WHERE " + column + "=? FOR UPDATE",
                (row, index) -> new Draft(row.getObject("id", UUID.class), row.getString("username"), row.getString("email"),
                        row.getString("password_hash"), row.getString("display_name"), row.getString("token_hash"),
                        row.getTimestamp("token_expires_at").toInstant(), row.getTimestamp("expires_at").toInstant(),
                        row.getString("email_key"), row.getTimestamp("created_at").toInstant()), value).stream().findFirst();
    }

    public void rotate(UUID id, String hash, Instant expiry, String emailKey) {
        jdbc.update("UPDATE account_registration_drafts SET token_hash=?,token_expires_at=?,email_key=? WHERE id=?",
                hash, Timestamp.from(expiry), emailKey, id);
    }

    public void delete(UUID id) { jdbc.update("DELETE FROM account_registration_drafts WHERE id=?", id); }

    public List<Draft> expired(Instant at) {
        return jdbc.query("SELECT id,email_key FROM account_registration_drafts WHERE expires_at<=? LIMIT 100 FOR UPDATE SKIP LOCKED",
                (row, index) -> new Draft(row.getObject("id", UUID.class), null, null, null, null, null,
                        null, null, row.getString("email_key"), null), Timestamp.from(at));
    }
}
