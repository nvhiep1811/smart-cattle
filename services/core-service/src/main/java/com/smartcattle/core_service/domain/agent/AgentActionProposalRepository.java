package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
@RequiredArgsConstructor
public class AgentActionProposalRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final AgentActionProposalInput input;

    public record ProposalRow(UUID id, UUID conversationId, UUID farmId, UUID createdBy,
                              String toolName, String targetKind, UUID targetId,
                              AgentActionCommand proposedChanges,
                              String confirmationStatus, String executionStatus, Instant expiresAt,
                              boolean expired, UUID resultResourceId, Instant executedAt,
                              UUID auditReference) { }

    public ProposalRow create(UUID farmId, UUID actorId, UUID conversationId, CreateRequest request) {
        String targetKind = request.barnId() != null ? "BARN" : "CATTLE";
        UUID targetId = request.barnId() != null ? request.barnId() : request.cattleId();
        return createTyped(farmId, actorId, conversationId, "care_schedule.create", targetKind,
                targetId, new AgentActionCommand.CareSchedule(request));
    }

    ProposalRow createTyped(UUID farmId, UUID actorId, UUID conversationId, String toolName,
                            String targetKind, UUID targetId, AgentActionCommand command) {
        String payload = json.writeValueAsString(command.payload());
        if (payload.getBytes(StandardCharsets.UTF_8).length > 8192) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Proposal payload is too large");
        }
        if (!input.parseStored(toolName, json.readTree(payload)).equals(command)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Action tool and payload do not match");
        }
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO agent_action_proposals
                    (id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes)
                SELECT ?,c.id,c.farm_id,c.created_by,?,?,?,?::jsonb
                FROM agent_conversations c
                WHERE c.id=? AND c.farm_id=? AND c.created_by=?
                """, id, toolName, targetKind, targetId, payload, conversationId, farmId, actorId);
        if (inserted != 1) throw new AgentActionProposalNotFoundException();
        appendEvent(id, actorId, "CREATE");
        return findOwned(farmId, actorId, id);
    }

    public ProposalRow findOwned(UUID farmId, UUID actorId, UUID proposalId) {
        return owned(farmId, actorId, proposalId, false);
    }

    public ProposalRow lockOwned(UUID farmId, UUID actorId, UUID proposalId) {
        return owned(farmId, actorId, proposalId, true);
    }

    private ProposalRow owned(UUID farmId, UUID actorId, UUID proposalId, boolean lock) {
        String query = """
                SELECT p.id,p.conversation_id,p.farm_id,p.created_by,p.tool_name,p.target_kind,p.target_id,
                       p.proposed_changes::text AS proposed_changes,p.confirmation_status,
                       p.execution_status,p.expires_at,p.expires_at<=clock_timestamp() AS expired,
                       p.result_resource_id,p.executed_at,
                       (SELECT e.id FROM agent_action_proposal_events e WHERE e.proposal_id=p.id
                        ORDER BY e.event_seq DESC LIMIT 1) AS audit_reference
                FROM agent_action_proposals p
                JOIN agent_conversations c ON c.id=p.conversation_id AND c.farm_id=p.farm_id
                WHERE p.id=? AND p.farm_id=? AND p.created_by=? AND c.created_by=?
                """ + (lock ? " FOR UPDATE OF p" : "");
        List<ProposalRow> rows = jdbc.query(query, (result, number) -> new ProposalRow(
                        result.getObject("id", UUID.class), result.getObject("conversation_id", UUID.class),
                        result.getObject("farm_id", UUID.class), result.getObject("created_by", UUID.class),
                        result.getString("tool_name"), result.getString("target_kind"),
                        result.getObject("target_id", UUID.class),
                        input.parseStored(result.getString("tool_name"),
                                json.readTree(result.getString("proposed_changes"))),
                        result.getString("confirmation_status"), result.getString("execution_status"),
                        result.getObject("expires_at", Timestamp.class).toInstant(), result.getBoolean("expired"),
                        result.getObject("result_resource_id", UUID.class),
                        result.getObject("executed_at", Timestamp.class) == null ? null
                                : result.getObject("executed_at", Timestamp.class).toInstant(),
                        result.getObject("audit_reference", UUID.class)),
                proposalId, farmId, actorId, actorId);
        return rows.stream().findFirst().orElseThrow(AgentActionProposalNotFoundException::new);
    }

    public UUID appendEvent(UUID proposalId, UUID actorId, String type) {
        UUID eventId = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_action_proposal_events(id,proposal_id,actor_id,event_type) VALUES (?,?,?,?)",
                eventId, proposalId, actorId, type);
        return eventId;
    }

    public UUID appendFailureEvent(UUID proposalId, UUID actorId, ErrorCode failureCode) {
        UUID eventId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_action_proposal_events(id,proposal_id,actor_id,event_type,failure_code)
                VALUES (?,?,?,'EXEC_FAIL',?)
                """, eventId, proposalId, actorId, failureCode.name());
        return eventId;
    }

    public void setStatus(UUID proposalId, String status) {
        int changed = jdbc.update("""
                UPDATE agent_action_proposals SET confirmation_status=?,decided_at=clock_timestamp()
                WHERE id=? AND confirmation_status='PENDING'
                """, status, proposalId);
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT, "Proposal state changed");
    }

    public boolean trySetDecisionStatus(UUID proposalId, String status) {
        int changed = jdbc.update("""
                UPDATE agent_action_proposals SET confirmation_status=?,decided_at=clock_timestamp()
                WHERE id=? AND confirmation_status='PENDING' AND expires_at>clock_timestamp()
                """, status, proposalId);
        return changed == 1;
    }

    public boolean markSucceeded(UUID proposalId, UUID careId) {
        return jdbc.update("""
                UPDATE agent_action_proposals
                SET execution_status='SUCCEEDED',result_resource_id=?,executed_at=clock_timestamp()
                WHERE id=? AND confirmation_status='CONFIRMED_PENDING_EXECUTION'
                  AND execution_status='NOT_EXECUTED' AND expires_at>clock_timestamp()
                """, careId, proposalId) == 1;
    }

    public void requireUnexpiredSuccess(UUID proposalId) {
        Boolean valid = jdbc.queryForObject("""
                SELECT execution_status='SUCCEEDED' AND expires_at>clock_timestamp()
                FROM agent_action_proposals WHERE id=?
                """, Boolean.class, proposalId);
        if (!Boolean.TRUE.equals(valid)) throw new AgentActionProposalExpiredException();
    }

    public boolean markExecutionExpired(UUID proposalId) {
        return jdbc.update("""
                UPDATE agent_action_proposals SET execution_status='EXPIRED'
                WHERE id=? AND confirmation_status='CONFIRMED_PENDING_EXECUTION'
                  AND execution_status='NOT_EXECUTED' AND expires_at<=clock_timestamp()
                """, proposalId) == 1;
    }
}
