package com.smartcattle.core_service.domain.mcp.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpProposalFeedUnitRepository {
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void capture(UUID farm, UUID proposal, String unit) {
        int inserted = jdbc.update("""
                INSERT INTO mcp_proposal_feed_units(proposal_id, unit)
                SELECT id, ? FROM agent_action_proposals
                WHERE id=? AND farm_id=? AND origin='MCP' AND approval_mode='SELF'
                  AND tool_name IN ('feeding_schedule.create', 'feeding_log.create')
                """, unit, proposal, farm);
        if (inserted != 1) throw new AppException(ErrorCode.CONFLICT, "Could not capture the proposal feed unit");
    }

    public Optional<String> find(UUID farm, UUID proposal) {
        return jdbc.query("""
                SELECT u.unit FROM mcp_proposal_feed_units u
                JOIN agent_action_proposals p ON p.id=u.proposal_id
                WHERE u.proposal_id=? AND p.farm_id=? AND p.origin='MCP' AND p.approval_mode='SELF'
                """, (row, index) -> row.getString("unit"), proposal, farm).stream().findFirst();
    }
}
