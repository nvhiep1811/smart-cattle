package com.smartcattle.core_service.domain.mcp.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpRefreshTokenRepository {
    private final JdbcTemplate jdbc;
    public record Stored(UUID grantId, String resource, Instant idleExpiry, boolean consumed) { }

    public Optional<Stored> find(byte[] digest) {
        return jdbc.query("""
                SELECT grant_id, resource, idle_expires_at, consumed_at
                FROM mcp_oauth_refresh_tokens WHERE token_digest=?
                """, (rs, row) -> new Stored(rs.getObject("grant_id", UUID.class), rs.getString("resource"),
                rs.getTimestamp("idle_expires_at").toInstant(), rs.getTimestamp("consumed_at") != null), digest)
                .stream().findFirst();
    }

    public boolean lockGrant(UUID grantId) {
        return !jdbc.queryForList("SELECT id FROM mcp_grants WHERE id=? FOR UPDATE", UUID.class, grantId).isEmpty();
    }

    public void insert(byte[] digest, UUID grant, String resource, Instant issuedAt, Instant expiresAt, Instant grantExpiry) {
        jdbc.update("""
                INSERT INTO mcp_oauth_refresh_tokens(token_digest, grant_id, resource, issued_at, idle_expires_at, grant_expires_at)
                VALUES (?,?,?,?,?,?)
                """, digest, grant, resource, Timestamp.from(issuedAt), Timestamp.from(expiresAt), Timestamp.from(grantExpiry));
    }

    public void consume(byte[] digest, Instant when) {
        int updated = jdbc.update("UPDATE mcp_oauth_refresh_tokens SET consumed_at=? WHERE token_digest=? AND consumed_at IS NULL",
                Timestamp.from(when), digest);
        if (updated != 1) throw new IllegalStateException("MCP refresh credential changed while its grant was locked");
    }

    public void removeExpired(Instant now) {
        jdbc.update("""
                DELETE FROM mcp_oauth_refresh_tokens WHERE token_digest IN (
                    SELECT token_digest FROM mcp_oauth_refresh_tokens
                    WHERE grant_expires_at <= ? ORDER BY grant_expires_at, token_digest
                    LIMIT 1000 FOR UPDATE SKIP LOCKED
                )
                """, Timestamp.from(now));
    }
}
