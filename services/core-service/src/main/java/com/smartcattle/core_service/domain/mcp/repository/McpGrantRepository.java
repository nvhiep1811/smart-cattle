package com.smartcattle.core_service.domain.mcp.repository;

import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Grant;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Connection;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.List;

@Repository
@ConditionalOnProperty(prefix = "app.mcp", name = "enabled", havingValue = "true")
public class McpGrantRepository {
    private final JdbcTemplate jdbc;
    public McpGrantRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public Optional<Grant> find(UUID id) {
        if (id == null) return Optional.empty();
        return jdbc.query("""
                SELECT id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at,revoked_at,authentication_generation
                FROM mcp_grants WHERE id=?
                """, (rs, row) -> {
            Timestamp revoked = rs.getTimestamp("revoked_at");
            return new Grant(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                    rs.getObject("farm_id", UUID.class), rs.getString("client_id"),
                    Set.of(rs.getString("scopes").split(" ")), rs.getLong("user_token_version"),
                    rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("expires_at").toInstant(),
                    revoked == null ? null : revoked.toInstant(), rs.getLong("authentication_generation"));
        }, id).stream().findFirst();
    }
    /** Internal consent persistence. Caller must validate authenticated consent before invoking. */
    public void insert(Grant grant) {
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at,revoked_at,authentication_generation)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """, grant.id(), grant.userId(), grant.farmId(), grant.clientId(),
                String.join(" ", grant.scopes().stream().sorted().toList()), grant.userTokenVersion(),
                Timestamp.from(grant.createdAt()), Timestamp.from(grant.expiresAt()),
                grant.revokedAt() == null ? null : Timestamp.from(grant.revokedAt()), grant.authenticationGeneration());
    }
    public boolean revoke(UUID id, UUID actorId, Instant revokedAt) {
        return jdbc.update("UPDATE mcp_grants SET revoked_at=? WHERE id=? AND user_id=? AND revoked_at IS NULL",
                Timestamp.from(revokedAt), id, actorId) == 1;
    }
    public List<Connection> connections(UUID actorId) {
        return jdbc.query("""
                SELECT g.id,g.client_id,f.name,g.scopes,g.expires_at,g.revoked_at
                FROM mcp_grants g JOIN farms f ON f.id=g.farm_id
                WHERE g.user_id=? ORDER BY g.created_at DESC,g.id DESC LIMIT 100
                """, (rs, row) -> new Connection(rs.getObject("id", UUID.class), rs.getString("client_id"),
                rs.getString("name"), rs.getString("scopes"), rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("revoked_at") == null ? null : rs.getTimestamp("revoked_at").toInstant()), actorId);
    }
}
