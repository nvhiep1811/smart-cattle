package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.OwnerSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.AuthorizedDecision;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Reader;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalAuthorizationRepository;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalRepository;
import jakarta.persistence.EntityManager;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.util.UUID;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/** Source kill switches and live Worker authority, independent of a running MCP/OAuth server. */
@Service @RequiredArgsConstructor
public class DelegatedProposalAuthorization {
    private final TenantAccessPolicy access;
    private final DelegatedProposalAuthorizationRepository rights;
    private final ProposalOriginRegistry origins;
    private final DelegatedProposalRepository delegated;
    private final ObjectProvider<HumanApprovalSessionPolicy> browser;
    private final EntityManager entities;
    private final AuthenticatedSessionOrigins sessionOrigins;
    private final MembershipSessionAccess membershipSessions;

    public Reader requireReader(UUID farm) {
        if (farm == null) throw new AppException(ErrorCode.INVALID_INPUT);
        var actor = domainActor(); access.require(farm, false);
        var member = rights.member(farm, actor.getId());
        if (member.tokenVersion() != actor.getTokenVersion()
                || !(member.role().equals("FARM_OWNER") || member.role().equals("FIELD_WORKER"))) throw denied();
        return new Reader(actor.getId(), member.role().equals("FARM_OWNER"));
    }
    /** Queue metadata is origin-gated, but never claims that a stale request is still executable. */
    public Set<Origin> readableOrigins(UUID farm) {
        return origins.readable(farm);
    }
    public Set<String> readableMcpClients() {
        return origins.readableClients(Origin.MCP);
    }

    /** One ordered lock set for both actors, followed by fresh SQL and browser authority checks. */
    public AuthorizedDecision lockAndRequireOwner(Authentication authentication, UUID proposalId) {
        var sessions = browser.getIfAvailable();
        if (sessions == null) throw denied();
        var actor = sessions.require(authentication);
        var requester = delegated.requester(proposalId);
        sessions.requireFarm(authentication, requester.farmId());
        var member = rights.member(requester.farmId(), actor.getId());
        var owner = new OwnerSnapshot(actor.getId(), member.id(), member.membershipVersion(), actor.getTokenVersion());
        rights.requireOwner(requester.farmId(), owner); // Never load the private payload for a non-Owner.
        rights.lock(requester, actor.getId());
        entities.clear();
        sessions.requireFarm(authentication, requester.farmId());
        rights.requireOwner(requester.farmId(), owner);
        // Check the approver before evaluating the requester's commercial policy.
        requireCurrent(requester);
        var stored = delegated.find(requester.farmId(), proposalId, true);
        if (stored.approver() != null && !stored.approver().equals(owner))
            throw new AppException(ErrorCode.CONFLICT, "Proposal is bound to another approval session version");
        var authorized = new AuthorizedDecision(stored, owner, sessionOrigins.from(authentication));
        requireCurrent(authorized);
        return authorized;
    }
    public void requireCurrent(AuthorizedDecision decision) {
        membershipSessions.require(decision.stored().proposal().farmId(), decision.authenticationOrigin());
        requireCurrent(decision.stored().requester());
        rights.requireOwner(decision.stored().proposal().farmId(), decision.owner());
        if (decision.stored().approver() != null && !decision.stored().approver().equals(decision.owner())) throw denied();
    }

    public RequesterSnapshot requireAgentRequester(UUID farm, UUID conversation) {
        var actor = domainActor();
        var membership = access.require(farm, false);
        if (membership.getFarmRole() != FarmRole.FIELD_WORKER) throw denied();
        var current = rights.member(farm, actor.getId());
        var snapshot = new RequesterSnapshot(Origin.INTERNAL_AGENT, farm, actor.getId(), current.id(),
                current.membershipVersion(), actor.getTokenVersion(), conversation, null, null);
        requireCurrent(snapshot);
        return snapshot;
    }
    /** Trusted protocol adapter supplies identity, never a repository projection or bearer credential. */
    public RequesterSnapshot requireClientRequester(Context context, long tokenVersion, UUID grantId) {
        if (context == null || !context.scopes().contains("mcp.propose")) throw denied();
        var member = rights.member(context.farmId(), context.actorId());
        var snapshot = new RequesterSnapshot(Origin.MCP, context.farmId(), context.actorId(), member.id(),
                member.membershipVersion(), tokenVersion, null, context.clientId(), grantId);
        requireCurrent(snapshot);
        return snapshot;
    }
    public void requireCurrent(RequesterSnapshot requester) {
        rights.requireCurrent(requester);
        origins.requireCurrent(requester);
    }
    public void lock(RequesterSnapshot requester, UUID owner) {
        rights.lock(requester, owner);
        requireCurrent(requester);
    }
    public void requireSubmissionIdentity(RequesterSnapshot requester) {
        var actor = domainActor();
        if (!actor.getId().equals(requester.userId()) || actor.getTokenVersion() != requester.tokenVersion()) throw denied();
        requireCurrent(requester);
    }
    private User domainActor() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || !(authentication.getPrincipal() instanceof User user)) throw denied();
        return user;
    }
    private AppException denied() { return new AppException(ErrorCode.FORBIDDEN); }
}
