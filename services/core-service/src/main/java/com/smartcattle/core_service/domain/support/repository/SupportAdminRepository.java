package com.smartcattle.core_service.domain.support.repository;

import java.util.UUID;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Current authority for support commands, held until their transaction commits. */
@Repository
@RequiredArgsConstructor
public class SupportAdminRepository {
    private final JdbcTemplate jdbc;

    public boolean lockActive(UUID actor) {
        return lockActive(actor, actor).contains(actor);
    }

    public Set<UUID> lockActive(UUID actor, UUID assignee) {
        // Assignment may lock two accounts: use the same UUID order as account administration.
        return Set.copyOf(jdbc.query("""
                SELECT id FROM users WHERE id IN (?,?) AND enabled=true AND platform_role='SUPER_ADMIN'
                ORDER BY id FOR SHARE
                """, (row, index) -> row.getObject(1, UUID.class), actor, assignee));
    }
}
