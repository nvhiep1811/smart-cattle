package com.smartcattle.core_service.domain.business_tool.repository;

import com.smartcattle.core_service.domain.business_tool.api.DelegatedProposalLookup;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.DelegatedProposalProperties;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Decision;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.OwnerSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Stored;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Reader;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Filter;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.View;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.ApprovalMode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import java.util.ArrayList;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Owns only delegation metadata; parsing, root storage and lifecycle stay in the shared engine. */
@Repository @RequiredArgsConstructor
public class DelegatedProposalRepository implements DelegatedProposalLookup {
    private final JdbcTemplate jdbc;
    private final ProposalRepository proposals;
    private final DelegatedProposalProperties properties;

    /** Mode-only idempotency lookup: never returns payloads across approval paths. Caller holds authority locks. */
    public Optional<ApprovalMode> mcpMode(Context context, String tool, UUID key) {
        return jdbc.query("""
                SELECT approval_mode FROM agent_action_proposals WHERE origin='MCP' AND farm_id=?
                    AND created_by=? AND mcp_client_id=? AND tool_name=? AND mcp_idempotency_key=?
                """, (row, n) -> ApprovalMode.valueOf(row.getString(1)), context.farmId(), context.actorId(), context.clientId(), tool, key)
                .stream().findFirst();
    }
    /** Client/requester/farm constrained locator, with no payload access for foreign proposals. */
    public Optional<UUID> mcpId(Context context, UUID id) {
        return jdbc.query("""
                SELECT id FROM agent_action_proposals WHERE id=? AND origin='MCP' AND approval_mode='OWNER'
                    AND farm_id=? AND created_by=? AND mcp_client_id=?
                """, (row, n) -> row.getObject(1, UUID.class), id, context.farmId(), context.actorId(), context.clientId())
                .stream().findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void bind(UUID proposal, RequesterSnapshot requester, UUID key, String fingerprint) {
        jdbc.update("""
                INSERT INTO business_proposal_delegations(proposal_id,farm_id,requester_id,requester_membership_id,
                    requester_membership_version,requester_token_version,request_key,request_fingerprint)
                VALUES (?,?,?,?,?,?,?,?)
                """, proposal, requester.farmId(), requester.userId(), requester.membershipId(), requester.membershipVersion(),
                requester.tokenVersion(), key, fingerprint);
    }
    private record Binding(RequesterSnapshot requester, OwnerSnapshot owner, Decision decision, UUID actor) { }
    public Stored find(UUID farm, UUID proposal, boolean lock) {
        try { return load(farm, proposal, lock); }
        catch (DataAccessException failure) { throw DelegatedProposalLockFailures.translate(failure); }
    }
    private Stored load(UUID farm, UUID proposal, boolean lock) {
        var root = proposals.findDelegated(farm, proposal, lock);
        var bindings = jdbc.query("""
                SELECT b.*,p.origin,p.conversation_id,p.mcp_client_id,p.mcp_grant_id
                FROM business_proposal_delegations b JOIN agent_action_proposals p ON p.id=b.proposal_id
                WHERE b.proposal_id=? AND b.farm_id=?
                """ + (lock ? " FOR UPDATE OF b" : ""), (row, n) -> {
            var requester = new RequesterSnapshot(Origin.valueOf(row.getString("origin")), farm,
                    row.getObject("requester_id", UUID.class), row.getObject("requester_membership_id", UUID.class),
                    row.getLong("requester_membership_version"), row.getLong("requester_token_version"),
                    row.getObject("conversation_id", UUID.class), row.getString("mcp_client_id"), row.getObject("mcp_grant_id", UUID.class));
            UUID ownerId = row.getObject("approver_id", UUID.class);
            OwnerSnapshot owner = ownerId == null ? null : new OwnerSnapshot(ownerId, row.getObject("approver_membership_id", UUID.class),
                    row.getLong("approver_membership_version"), row.getLong("approver_token_version"));
            String decision = row.getString("decision");
            return new Binding(requester, owner, decision == null ? null : Decision.valueOf(decision), row.getObject("decision_actor_id", UUID.class));
        }, proposal, farm);
        if (bindings.size() != 1) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
        var binding = bindings.getFirst();
        return new Stored(root, binding.requester(), binding.owner(), binding.decision(), binding.actor());
    }
    public Optional<Stored> replay(RequesterSnapshot requester, String tool, UUID key) {
        var ids = jdbc.query("""
                SELECT p.id FROM agent_action_proposals p JOIN business_proposal_delegations b ON b.proposal_id=p.id
                WHERE p.approval_mode='OWNER' AND p.origin=? AND p.farm_id=? AND p.created_by=? AND p.tool_name=? AND b.request_key=?
                    AND ((p.origin='INTERNAL_AGENT' AND p.conversation_id=?::uuid) OR (p.origin='MCP' AND p.mcp_client_id=?))
                """, (row, n) -> row.getObject(1, UUID.class), requester.origin().name(), requester.farmId(), requester.userId(), tool, key,
                requester.conversationId(), requester.clientId());
        return ids.stream().findFirst().map(id -> find(requester.farmId(), id, true));
    }
    public String fingerprint(UUID proposal) {
        return jdbc.queryForObject("SELECT request_fingerprint FROM business_proposal_delegations WHERE proposal_id=?", String.class, proposal);
    }
    /** Locator metadata only. The caller must authorize the farm before loading any proposal payload. */
    public RequesterSnapshot requester(UUID id) {
        return jdbc.query("""
                SELECT b.farm_id,b.requester_id,b.requester_membership_id,b.requester_membership_version,
                    b.requester_token_version,p.origin,p.conversation_id,p.mcp_client_id,p.mcp_grant_id
                FROM business_proposal_delegations b JOIN agent_action_proposals p ON p.id=b.proposal_id AND p.farm_id=b.farm_id
                WHERE p.id=? AND p.approval_mode='OWNER'
                """, (row, n) -> new RequesterSnapshot(Origin.valueOf(row.getString("origin")), row.getObject("farm_id", UUID.class),
                        row.getObject("requester_id", UUID.class), row.getObject("requester_membership_id", UUID.class),
                        row.getLong("requester_membership_version"), row.getLong("requester_token_version"),
                        row.getObject("conversation_id", UUID.class), row.getString("mcp_client_id"), row.getObject("mcp_grant_id", UUID.class)), id)
                .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
    }
    @Transactional(propagation = Propagation.MANDATORY)
    public void decide(Stored stored, Decision decision, UUID actor, OwnerSnapshot owner) {
        if (decision == null || actor == null || (decision == Decision.APPROVE) != (owner != null))
            throw new AppException(ErrorCode.INVALID_INPUT);
        int changed = jdbc.update("""
                UPDATE business_proposal_delegations b SET decision=?,decision_actor_id=?,decided_at=p.decided_at,
                    approver_id=?,approver_membership_id=?,approver_membership_version=?,approver_token_version=?
                FROM agent_action_proposals p WHERE b.proposal_id=p.id AND b.proposal_id=? AND b.farm_id=?
                    AND b.decision IS NULL AND p.confirmation_status=? AND p.decided_at IS NOT NULL
                """, decision.name(), actor, owner == null ? null : owner.userId(), owner == null ? null : owner.membershipId(),
                owner == null ? null : owner.membershipVersion(), owner == null ? null : owner.tokenVersion(),
                stored.proposal().id(), stored.proposal().farmId(), decision == Decision.APPROVE ? "CONFIRMED_PENDING_EXECUTION" : "REJECTED");
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT, "Proposal already has a decision");
    }
    public void requireUnexpired(UUID farm, UUID id) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM agent_action_proposals WHERE farm_id=? AND id=? AND approval_mode='OWNER'
                    AND expires_at>clock_timestamp())
                """, Boolean.class, farm, id))) throw new AppException(ErrorCode.CONFLICT, "Proposal expired before commit");
    }
    /** Does not load proposed_changes or result_resource_id. Details have a separate current object-scope check. */
    public PageResponse<View> metadata(UUID farm, Reader reader, Filter filter, Set<Origin> origins, Set<String> allowedClients) {
        String state = """
                CASE WHEN p.execution_status='SUCCEEDED' THEN 'SUCCEEDED'
                  WHEN p.confirmation_status='EXPIRED' OR (p.confirmation_status IN ('PENDING','CONFIRMED_PENDING_EXECUTION')
                    AND (p.execution_status='EXPIRED' OR p.expires_at<=CURRENT_TIMESTAMP)) THEN 'EXPIRED'
                  ELSE p.confirmation_status END
                """;
        String where = """
                FROM agent_action_proposals p JOIN business_proposal_delegations b ON b.proposal_id=p.id AND b.farm_id=p.farm_id
                WHERE p.approval_mode='OWNER' AND p.farm_id=? AND (? OR p.created_by=?)
                    AND p.origin=ANY(string_to_array(?,','))
                    AND EXISTS(SELECT 1 FROM farm_memberships m JOIN users u ON u.id=m.user_id
                      WHERE m.id=b.requester_membership_id AND m.farm_id=p.farm_id AND m.user_id=p.created_by
                        AND m.farm_role='FIELD_WORKER' AND m.status='ACTIVE' AND m.version=b.requester_membership_version
                        AND u.enabled AND u.email_verified AND u.platform_role IS NULL AND u.token_version=b.requester_token_version)
                    AND ((p.origin='INTERNAL_AGENT' AND EXISTS(SELECT 1 FROM agent_conversations c
                           WHERE c.id=p.conversation_id AND c.farm_id=p.farm_id AND c.created_by=p.created_by))
                      OR (p.origin='MCP' AND p.mcp_client_id=ANY(string_to_array(?,',')) AND EXISTS(SELECT 1 FROM mcp_grants g
                           WHERE g.id=p.mcp_grant_id AND g.farm_id=p.farm_id AND g.user_id=p.created_by AND g.client_id=p.mcp_client_id
                             AND g.user_token_version=b.requester_token_version AND g.revoked_at IS NULL
                             AND g.created_at<=CURRENT_TIMESTAMP AND g.expires_at>CURRENT_TIMESTAMP
                             AND string_to_array(g.scopes,' ') @> ARRAY['mcp.propose']::text[])))
                """ + (filter.status() == null ? "" : " AND (" + state + ")=?");
        var args = new ArrayList<Object>();
        args.add(farm); args.add(reader.owner()); args.add(reader.userId()); args.add(origins.stream().map(Enum::name).sorted().collect(Collectors.joining(",")));
        args.add(allowedClients.stream().sorted().collect(Collectors.joining(",")));
        if (filter.status() != null) args.add(filter.status());
        long total = jdbc.queryForObject("SELECT count(*) " + where, Long.class, args.toArray());
        args.add(filter.size()); args.add((long) filter.page() * filter.size());
        var items = jdbc.query("""
                SELECT p.id,p.farm_id,p.tool_name,p.created_by,p.confirmation_status,p.execution_status,p.expires_at,
                    p.expires_at<=CURRENT_TIMESTAMP AS expired,b.decision,b.approver_id
                """ + where + " ORDER BY p.created_at DESC,p.id DESC LIMIT ? OFFSET ?", (row, n) -> {
            String confirmation = row.getString("confirmation_status"), execution = row.getString("execution_status");
            if (row.getBoolean("expired") && confirmation.equals("PENDING")) confirmation = "EXPIRED";
            if (row.getBoolean("expired") && confirmation.equals("CONFIRMED_PENDING_EXECUTION") && execution.equals("NOT_EXECUTED")) execution = "EXPIRED";
            UUID id = row.getObject("id", UUID.class); String decision = row.getString("decision"), tool = row.getString("tool_name");
            return new View(id, farm, tool, ApprovalMode.OWNER, confirmation, execution, decision == null ? null : Decision.valueOf(decision),
                    row.getTimestamp("expires_at").toInstant(), "/api/v1/approvals/delegated/" + id, null,
                    row.getObject("created_by", UUID.class), execution.equals("SUCCEEDED") ? row.getObject("approver_id", UUID.class) : null, null,
                    Set.of("care_record.create", "feeding_log.create", "vaccination_record.create").contains(tool));
        }, args.toArray());
        return PageResponse.of(items, filter.page(), filter.size(), total);
    }
    /** Caller holds the farm lock; replay is checked before consuming a pending slot. */
    public void requireCapacity(RequesterSnapshot requester) {
        var counts = jdbc.queryForMap("""
                SELECT count(*) AS farm_pending,count(*) FILTER (WHERE created_by=?) AS requester_pending
                FROM agent_action_proposals WHERE farm_id=? AND approval_mode='OWNER' AND expires_at>clock_timestamp()
                    AND confirmation_status IN ('PENDING','CONFIRMED_PENDING_EXECUTION') AND execution_status='NOT_EXECUTED'
                """, requester.userId(), requester.farmId());
        if (((Number) counts.get("requester_pending")).longValue() >= properties.requesterPendingCap())
            throw new AppException(ErrorCode.TOO_MANY_REQUESTS, "Requester pending proposal limit reached");
        if (((Number) counts.get("farm_pending")).longValue() >= properties.farmPendingCap())
            throw new AppException(ErrorCode.TOO_MANY_REQUESTS, "Farm pending proposal limit reached");
    }
}
