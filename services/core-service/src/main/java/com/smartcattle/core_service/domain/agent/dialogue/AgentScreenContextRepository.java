package com.smartcattle.core_service.domain.agent.dialogue;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Farm-scoped lookups behind {@link AgentScreenContextResolver}; every query is bound to the caller's farm. */
@Repository
@RequiredArgsConstructor
class AgentScreenContextRepository {
    private final JdbcTemplate jdbc;

    record CattleRow(String code, String barnName) { }

    record TaskRow(String title, UUID assignedMembershipId) { }

    Optional<CattleRow> findCattle(UUID farmId, UUID cattleId) {
        return jdbc.query("""
                SELECT c.code, b.name
                FROM cattle c
                LEFT JOIN barns b ON b.id = c.barn_id AND b.farm_id = c.farm_id
                WHERE c.farm_id = ? AND c.id = ? AND c.deleted_at IS NULL
                """, (rs, n) -> new CattleRow(rs.getString(1), rs.getString(2)), farmId, cattleId)
                .stream().findFirst();
    }

    Optional<String> findBarnName(UUID farmId, UUID barnId) {
        return jdbc.query("""
                SELECT name FROM barns WHERE farm_id = ? AND id = ?
                """, (rs, n) -> rs.getString(1), farmId, barnId).stream().findFirst();
    }

    Optional<TaskRow> findTask(UUID farmId, UUID taskId) {
        return jdbc.query("""
                SELECT title, assigned_membership_id
                FROM work_tasks
                WHERE farm_id = ? AND id = ?
                """, (rs, n) -> new TaskRow(rs.getString(1), rs.getObject(2, UUID.class)), farmId, taskId)
                .stream().findFirst();
    }
}
