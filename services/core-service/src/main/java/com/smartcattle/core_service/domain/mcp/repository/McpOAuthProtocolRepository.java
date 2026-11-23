package com.smartcattle.core_service.domain.mcp.repository;

import java.sql.Timestamp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistence seam for native OAuth consent serialization and bounded credential retention. */
@Repository @RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpOAuthProtocolRepository {
    private final JdbcTemplate jdbc;
    public void lockAuthorization(String id) {
        jdbc.queryForObject("SELECT id FROM oauth2_authorization WHERE id=? FOR UPDATE", String.class, id);
    }
    public void removeExpiredBefore(Instant deadline) {
        jdbc.update("""
                DELETE FROM oauth2_authorization WHERE id IN (
                    SELECT id FROM oauth2_authorization
                    WHERE COALESCE(access_token_expires_at,authorization_code_expires_at,protocol_created_at+interval '5 minutes')<?
                    ORDER BY protocol_created_at,id LIMIT 200 FOR UPDATE SKIP LOCKED
                )
                """, Timestamp.from(deadline));
    }
}
