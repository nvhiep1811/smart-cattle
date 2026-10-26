package com.smartcattle.core_service.domain.business_tool.proposal;

import com.smartcattle.core_service.domain.business_tool.api.SourceProposalSnapshot;
import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts;
import com.smartcattle.core_service.domain.business_tool.api.ProposalSnapshot;

import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;
import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalNotFoundException;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;

@Repository("agentActionProposalRepository")
@RequiredArgsConstructor
public class ProposalRepository implements ProposalDrafts {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final ActionPayloadCodec input;

    /** Only the root repository inserts/maps proposals; the caller inserts its binding in this transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID createDelegated(RequesterSnapshot requester, String tool, ValidatedAction action,
                                UUID requestKey, String fingerprint, Duration ttl) {
        if (CattleActionPayloads.supports(tool) || action != null && action.executionBasis() != null)
            throw new AppException(ErrorCode.FORBIDDEN);
        if (requester == null || requestKey == null || action == null || action.targetId() == null || ttl == null
                || ttl.compareTo(Duration.ofMillis(1)) < 0 || ttl.compareTo(Duration.ofHours(24)) > 0
                || fingerprint == null || !fingerprint.matches("[0-9a-f]{64}")) throw new AppException(ErrorCode.INVALID_INPUT);
        String payload = json.writeValueAsString(action.command().payload());
        if (payload.getBytes(StandardCharsets.UTF_8).length > 8192 || !input.parseStored(tool, payloadTree(payload)).equals(action.command()))
            throw new AppException(ErrorCode.INVALID_INPUT);
        UUID id = UUID.randomUUID();
        int inserted;
        if (requester.origin() == Origin.INTERNAL_AGENT) {
            inserted = jdbc.update("""
                    INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,
                        proposed_changes,approval_mode,created_at,expires_at)
                    SELECT ?,c.id,c.farm_id,c.created_by,?,?,?,?::jsonb,'OWNER',statement_timestamp(),statement_timestamp()+(?::bigint*interval '1 millisecond')
                    FROM agent_conversations c WHERE c.id=? AND c.farm_id=? AND c.created_by=?
                    """, id, tool, action.targetKind(), action.targetId(), payload, ttl.toMillis(),
                    requester.conversationId(), requester.farmId(), requester.userId());
        } else {
            inserted = jdbc.update("""
                    INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,
                        proposed_changes,approval_mode,origin,mcp_client_id,mcp_grant_id,mcp_idempotency_key,mcp_fingerprint,created_at,expires_at)
                    SELECT ?,NULL,g.farm_id,g.user_id,?,?,?,?::jsonb,'OWNER','MCP',g.client_id,g.id,?,?,statement_timestamp(),
                        LEAST(statement_timestamp()+(?::bigint*interval '1 millisecond'),g.expires_at)
                    FROM mcp_grants g WHERE g.id=? AND g.farm_id=? AND g.user_id=? AND g.client_id=?
                        AND g.user_token_version=? AND g.revoked_at IS NULL AND g.expires_at>clock_timestamp()
                        AND g.created_at<=clock_timestamp() AND string_to_array(g.scopes,' ') @> ARRAY['mcp.propose']::text[]
                    ON CONFLICT (mcp_client_id,created_by,farm_id,tool_name,mcp_idempotency_key) WHERE origin='MCP' DO NOTHING
                    """, id, tool, action.targetKind(), action.targetId(), payload, requestKey, fingerprint, ttl.toMillis(),
                    requester.grantId(), requester.farmId(), requester.userId(), requester.clientId(), requester.tokenVersion());
        }
        if (inserted != 1) throw new AppException(ErrorCode.CONFLICT, "Proposal source or idempotency state changed");
        appendEvent(id, requester.userId(), "CREATE");
        return id;
    }

    /** Internal OWNER projection, deliberately separate from every SELF read/lock/approval entry point. */
    public ProposalSnapshot findDelegated(UUID farm, UUID id, boolean lock) {
        String query = """
                SELECT p.id,p.conversation_id,p.farm_id,p.created_by,p.tool_name,p.target_kind,p.target_id,
                    p.proposed_changes::text AS proposed_changes,p.execution_basis::text AS execution_basis,p.confirmation_status,p.execution_status,p.expires_at,
                    p.expires_at<=clock_timestamp() AS expired,p.result_resource_id,p.executed_at,
                    (SELECT e.id FROM agent_action_proposal_events e WHERE e.proposal_id=p.id ORDER BY e.event_seq DESC LIMIT 1) AS audit_reference
                FROM agent_action_proposals p WHERE p.id=? AND p.farm_id=? AND p.approval_mode='OWNER'
                """ + (lock ? " FOR UPDATE OF p" : "");
        return jdbc.query(query, (row, n) -> mapProposal(row), id, farm).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Transactional
    public SourceProposalSnapshot createMcp(Context context, UUID grantId, String toolName, ValidatedAction action,
                                     UUID requestKey, String fingerprint) {
        if (context == null || !context.scopes().contains("mcp.propose") || grantId == null || requestKey == null
                || action == null || fingerprint == null || !fingerprint.matches("[0-9a-f]{64}"))
            throw new AppException(ErrorCode.INVALID_INPUT);
        var grant = jdbc.query("""
                SELECT g.id FROM mcp_grants g JOIN users u ON u.id=g.user_id
                WHERE g.id=? AND g.user_id=? AND g.farm_id=? AND g.client_id=?
                  AND g.revoked_at IS NULL AND g.expires_at>clock_timestamp() AND g.created_at<=clock_timestamp()
                  AND string_to_array(g.scopes,' ') @> ARRAY['mcp.propose']::text[]
                  AND u.enabled=true AND u.email_verified=true AND u.token_version=g.user_token_version
                FOR SHARE OF g
                """, (rs, row) -> rs.getObject(1, UUID.class), grantId, context.actorId(), context.farmId(), context.clientId());
        if (grant.isEmpty()) throw new AppException(ErrorCode.FORBIDDEN);
        String payload = json.writeValueAsString(action.command().payload());
        if (payload.getBytes(StandardCharsets.UTF_8).length > 8192
                || !input.parseStored(toolName, payloadTree(payload)).equals(action.command()))
            throw new AppException(ErrorCode.INVALID_INPUT);
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,
                    proposed_changes,execution_basis,origin,mcp_client_id,mcp_grant_id,mcp_idempotency_key,mcp_fingerprint,expires_at)
                SELECT ?,NULL,g.farm_id,g.user_id,?,?,?,?::jsonb,?::jsonb,'MCP',g.client_id,g.id,?,?,
                    LEAST(clock_timestamp()+interval '10 minutes',g.expires_at)
                FROM mcp_grants g WHERE g.id=?
                ON CONFLICT (mcp_client_id,created_by,farm_id,tool_name,mcp_idempotency_key) WHERE origin='MCP' DO NOTHING
                """, id, toolName, action.targetKind(), action.targetId(), payload, basisJson(action.executionBasis()), requestKey, fingerprint, grantId);
        var result = mcpOwned(context, null, toolName, requestKey, false);
        if (!result.fingerprint().equals(fingerprint)) throw new AppException(ErrorCode.CONFLICT, "Idempotency key was used with a different proposal");
        if (inserted == 1) {
            appendEvent(result.proposal().id(), context.actorId(), "CREATE");
            return mcpOwned(context, result.proposal().id(), null, null, false);
        }
        return result;
    }

    public SourceProposalSnapshot findMcpOwned(Context context, UUID id) { return mcpOwned(context, id, null, null, false); }
    public SourceProposalSnapshot lockMcpOwned(Context context, UUID id) { return mcpOwned(context, id, null, null, true); }
    public Optional<SourceProposalSnapshot> findMcpReplay(Context context, String tool, UUID key) {
        var ids = jdbc.query("""
                SELECT id FROM agent_action_proposals WHERE origin='MCP' AND farm_id=? AND created_by=?
                  AND mcp_client_id=? AND tool_name=? AND mcp_idempotency_key=?
                """, (rs, n) -> rs.getObject(1, UUID.class), context.farmId(), context.actorId(), context.clientId(), tool, key);
        return ids.stream().findFirst().map(id -> findMcpOwned(context, id));
    }
    /** Opaque browser locator: only the original creator can resolve stored source scope. */
    public SourceProposalSnapshot findMcpForCreator(UUID actor, UUID id) {
        var scopes = jdbc.query("""
                SELECT farm_id,mcp_client_id FROM agent_action_proposals
                WHERE id=? AND created_by=? AND origin='MCP'
                """, (rs, n) -> new Context(actor, rs.getObject(1, UUID.class), rs.getString(2), Set.of("mcp.propose")), id, actor);
        if (scopes.isEmpty()) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
        return findMcpOwned(scopes.getFirst(), id);
    }
    private SourceProposalSnapshot mcpOwned(Context context, UUID id, String tool, UUID key, boolean lock) {
        if (context == null || id == null && (tool == null || key == null)) throw new AppException(ErrorCode.INVALID_INPUT);
        String query = """
                SELECT p.id,p.conversation_id,p.farm_id,p.created_by,p.tool_name,p.target_kind,p.target_id,
                    p.proposed_changes::text AS proposed_changes,p.execution_basis::text AS execution_basis,p.confirmation_status,p.execution_status,p.expires_at,
                    p.expires_at<=clock_timestamp() AS expired,p.result_resource_id,p.executed_at,
                    (SELECT e.id FROM agent_action_proposal_events e WHERE e.proposal_id=p.id ORDER BY e.event_seq DESC LIMIT 1) AS audit_reference,
                    p.mcp_client_id,p.mcp_grant_id,p.mcp_idempotency_key,p.mcp_fingerprint
                FROM agent_action_proposals p
                WHERE p.origin='MCP' AND p.approval_mode='SELF' AND p.farm_id=? AND p.created_by=? AND p.mcp_client_id=?
                  AND ((?::uuid IS NOT NULL AND p.id=?::uuid) OR (?::uuid IS NULL AND p.tool_name=? AND p.mcp_idempotency_key=?::uuid))
                """ + (lock ? " FOR UPDATE OF p" : "");
        return jdbc.query(query, (rs, row) -> new SourceProposalSnapshot(mapProposal(rs), rs.getString("mcp_client_id"),
                        rs.getObject("mcp_grant_id", UUID.class), rs.getString("mcp_fingerprint")),
                context.farmId(), context.actorId(), context.clientId(), id, id, id, tool, key).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private ProposalSnapshot mapProposal(ResultSet result) throws SQLException {
        return new ProposalSnapshot(result.getObject("id", UUID.class), result.getObject("conversation_id", UUID.class),
                result.getObject("farm_id", UUID.class), result.getObject("created_by", UUID.class), result.getString("tool_name"),
                result.getString("target_kind"), result.getObject("target_id", UUID.class),
                input.parseStored(result.getString("tool_name"), payloadTree(result.getString("proposed_changes"))),
                result.getString("confirmation_status"), result.getString("execution_status"), result.getTimestamp("expires_at").toInstant(),
                result.getBoolean("expired"), result.getObject("result_resource_id", UUID.class),
                result.getTimestamp("executed_at") == null ? null : result.getTimestamp("executed_at").toInstant(), result.getObject("audit_reference", UUID.class),
                readBasis(result.getString("execution_basis")));
    }

    private CattleActionPayloads.Basis readBasis(String value) {
        return value == null ? null : json.readValue(value, CattleActionPayloads.Basis.class);
    }
    private String basisJson(CattleActionPayloads.Basis basis) {
        return basis == null ? null : json.writeValueAsString(basis);
    }

    public ProposalSnapshot create(UUID farmId, UUID actorId, UUID conversationId, CreateRequest request) {
        String targetKind = request.barnId() != null ? "BARN" : "CATTLE";
        UUID targetId = request.barnId() != null ? request.barnId() : request.cattleId();
        return createTyped(farmId, actorId, conversationId, "care_schedule.create", targetKind,
                targetId, new BusinessActionCommand.CareSchedule(request));
    }

    ProposalSnapshot createTyped(UUID farmId, UUID actorId, UUID conversationId, String toolName,
                            String targetKind, UUID targetId, BusinessActionCommand command) {
        return createTyped(farmId, actorId, conversationId, toolName,
                new ValidatedAction(command, targetKind, targetId, command.payload()));
    }

    public ProposalSnapshot createTyped(UUID farmId, UUID actorId, UUID conversationId, String toolName, ValidatedAction action) {
        BusinessActionCommand command = action.command();
        String payload = json.writeValueAsString(command.payload());
        if (payload.getBytes(StandardCharsets.UTF_8).length > 8192) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Proposal payload is too large");
        }
        if (!input.parseStored(toolName, payloadTree(payload)).equals(command)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Action tool and payload do not match");
        }
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO agent_action_proposals
                    (id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,execution_basis)
                SELECT ?,c.id,c.farm_id,c.created_by,?,?,?,?::jsonb,?::jsonb
                FROM agent_conversations c
                WHERE c.id=? AND c.farm_id=? AND c.created_by=?
                """, id, toolName, action.targetKind(), action.targetId(), payload,
                basisJson(action.executionBasis()), conversationId, farmId, actorId);
        if (inserted != 1) throw new ProposalNotFoundException();
        appendEvent(id, actorId, "CREATE");
        return findOwned(farmId, actorId, id);
    }

    public ProposalSnapshot findOwned(UUID farmId, UUID actorId, UUID proposalId) {
        return owned(farmId, actorId, proposalId, false);
    }

    public ProposalSnapshot lockOwned(UUID farmId, UUID actorId, UUID proposalId) {
        return owned(farmId, actorId, proposalId, true);
    }

    private ProposalSnapshot owned(UUID farmId, UUID actorId, UUID proposalId, boolean lock) {
        String query = """
                SELECT p.id,p.conversation_id,p.farm_id,p.created_by,p.tool_name,p.target_kind,p.target_id,
                       p.proposed_changes::text AS proposed_changes,p.execution_basis::text AS execution_basis,p.confirmation_status,
                       p.execution_status,p.expires_at,p.expires_at<=clock_timestamp() AS expired,
                       p.result_resource_id,p.executed_at,
                       (SELECT e.id FROM agent_action_proposal_events e WHERE e.proposal_id=p.id
                        ORDER BY e.event_seq DESC LIMIT 1) AS audit_reference
                FROM agent_action_proposals p
                JOIN agent_conversations c ON c.id=p.conversation_id AND c.farm_id=p.farm_id
                WHERE p.id=? AND p.approval_mode='SELF' AND p.farm_id=? AND p.created_by=? AND c.created_by=?
                """ + (lock ? " FOR UPDATE OF p" : "");
        List<ProposalSnapshot> rows = jdbc.query(query, (result, number) -> mapProposal(result),
                proposalId, farmId, actorId, actorId);
        return rows.stream().findFirst().orElseThrow(ProposalNotFoundException::new);
    }

    /** JSONB payloads may contain prices. Never round them through a binary double before typed validation. */
    private JsonNode payloadTree(String payload) {
        return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(payload);
    }

    /** Agent-origin rows of the actor's own conversations; the caller passes the tools its role may see. */
    public record ProposalListRow(ProposalSnapshot proposal, Instant createdAt, Instant decidedAt) { }

    private static final String LIST_FILTER = """
            FROM agent_action_proposals p
            JOIN agent_conversations c ON c.id=p.conversation_id AND c.farm_id=p.farm_id
            WHERE p.farm_id=? AND p.created_by=? AND c.created_by=?
              AND p.tool_name=ANY(?::text[])
              AND (?::uuid IS NULL OR p.conversation_id=?::uuid)
              AND (?::text IS NULL
                OR (?::text='PENDING' AND p.confirmation_status='PENDING' AND p.expires_at>clock_timestamp())
                OR (?::text='EXPIRED' AND (p.confirmation_status='EXPIRED'
                    OR (p.confirmation_status='PENDING' AND p.expires_at<=clock_timestamp())))
                OR (?::text IN ('CONFIRMED_PENDING_EXECUTION','REJECTED') AND p.confirmation_status=?::text))
            """;

    @Transactional(readOnly = true)
    public List<ProposalListRow> listOwned(UUID farmId, UUID actorId, Set<String> tools, UUID conversationId,
                                           String status, int page, int size) {
        return jdbc.query("""
                SELECT p.id,p.conversation_id,p.farm_id,p.created_by,p.tool_name,p.target_kind,p.target_id,
                       p.proposed_changes::text AS proposed_changes,p.execution_basis::text AS execution_basis,
                       p.confirmation_status,p.execution_status,p.expires_at,p.expires_at<=clock_timestamp() AS expired,
                       p.result_resource_id,p.executed_at,p.created_at,p.decided_at,
                       (SELECT e.id FROM agent_action_proposal_events e WHERE e.proposal_id=p.id
                        ORDER BY e.event_seq DESC LIMIT 1) AS audit_reference
                """ + LIST_FILTER + """
                ORDER BY p.created_at DESC,p.id DESC
                LIMIT ? OFFSET ?
                """, (result, number) -> new ProposalListRow(mapProposal(result),
                        result.getTimestamp("created_at").toInstant(),
                        result.getTimestamp("decided_at") == null ? null : result.getTimestamp("decided_at").toInstant()),
                listArgs(farmId, actorId, tools, conversationId, status, size, (long) page * size));
    }

    @Transactional(readOnly = true)
    public long countOwned(UUID farmId, UUID actorId, Set<String> tools, UUID conversationId, String status) {
        Long total = jdbc.queryForObject("SELECT count(*) " + LIST_FILTER, Long.class,
                listArgs(farmId, actorId, tools, conversationId, status));
        return total == null ? 0 : total;
    }

    private static Object[] listArgs(UUID farmId, UUID actorId, Set<String> tools, UUID conversationId,
                                     String status, Object... paging) {
        Object[] filter = {farmId, actorId, actorId, tools.toArray(String[]::new), conversationId, conversationId,
                status, status, status, status, status};
        Object[] args = Arrays.copyOf(filter, filter.length + paging.length);
        System.arraycopy(paging, 0, args, filter.length, paging.length);
        return args;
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
        if (!Boolean.TRUE.equals(valid)) throw new ProposalExpiredException();
    }

    public boolean markExecutionExpired(UUID proposalId) {
        return jdbc.update("""
                UPDATE agent_action_proposals SET execution_status='EXPIRED'
                WHERE id=? AND confirmation_status='CONFIRMED_PENDING_EXECUTION'
                  AND execution_status='NOT_EXECUTED' AND expires_at<=clock_timestamp()
                """, proposalId) == 1;
    }
}
