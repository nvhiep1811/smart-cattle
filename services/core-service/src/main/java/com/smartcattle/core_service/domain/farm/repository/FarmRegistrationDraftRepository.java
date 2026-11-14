package com.smartcattle.core_service.domain.farm.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class FarmRegistrationDraftRepository {
    private final JdbcTemplate jdbc;

    public boolean insert(Draft draft) {
        return jdbc.update("""
                INSERT INTO farm_registration_drafts
                (id,username,email,password_hash,display_name,farm_name,address,country_code,province_code,
                 token_hash,token_expires_at,expires_at,email_key,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT DO NOTHING
                """, draft.id(), draft.username(), draft.email(), draft.passwordHash(), draft.displayName(),
                draft.farmName(), draft.address(), draft.countryCode(), draft.provinceCode(), draft.tokenHash(),
                Timestamp.from(draft.tokenExpiresAt()), Timestamp.from(draft.expiresAt()), draft.emailKey(),
                Timestamp.from(draft.createdAt()), Timestamp.from(draft.createdAt())) == 1;
    }

    public Draft lockByTokenHash(String hash) {
        return jdbc.query("SELECT * FROM farm_registration_drafts WHERE token_hash=? FOR UPDATE",
                this::mapDraft, hash)
                .stream().findFirst().orElse(null);
    }

    public Draft lockByEmail(String email) {
        List<Draft> matches = jdbc.query("SELECT * FROM farm_registration_drafts WHERE email=? FOR UPDATE",
                this::mapDraft, email);
        return matches.stream().findFirst().orElse(null);
    }

    public void rotate(Draft draft, String hash, Instant tokenExpiry, String emailKey, Instant now) {
        jdbc.update("""
                UPDATE farm_registration_drafts SET token_hash=?,token_expires_at=?,email_key=?,updated_at=?
                WHERE id=?
                """, hash, Timestamp.from(tokenExpiry), emailKey, Timestamp.from(now), draft.id());
    }

    public void delete(UUID id) {
        jdbc.update("DELETE FROM farm_registration_drafts WHERE id=?", id);
    }

    public List<Draft> lockExpired(Instant now, int limit) {
        return jdbc.query("""
                SELECT * FROM farm_registration_drafts WHERE expires_at<=?
                ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED
                """, this::mapDraft, Timestamp.from(now), limit);
    }

    private Draft mapDraft(ResultSet rs, int row) throws SQLException {
        return new Draft(rs.getObject("id", UUID.class), rs.getString("username"),
                rs.getString("email"), rs.getString("password_hash"), rs.getString("display_name"),
                rs.getString("farm_name"), rs.getString("address"), rs.getString("country_code").trim(),
                rs.getString("province_code"), rs.getString("token_hash"),
                rs.getTimestamp("token_expires_at").toInstant(), rs.getTimestamp("expires_at").toInstant(),
                rs.getString("email_key"), rs.getTimestamp("created_at").toInstant());
    }

    public record Draft(UUID id, String username, String email, String passwordHash, String displayName,
                        String farmName, String address, String countryCode, String provinceCode, String tokenHash,
                        Instant tokenExpiresAt, Instant expiresAt, String emailKey, Instant createdAt) {
        @Override public String toString() { return "FarmRegistrationDraft[id=" + id + ", redacted]"; }
    }
}
