package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.agent.AgentActionProposalService;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.OwnerSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.AuthorizedDecision;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Reader;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalAuthorizationRepository;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalRepository;
import jakarta.persistence.EntityManager;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.service.McpClientRegistry;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.integration.mcp.McpProposalProperties;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import java.util.stream.Collectors;
import java.util.UUID;
import java.util.Set;
import java.util.EnumSet;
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
    private final AgentActionProposalService actions;
    private final SubscriptionFeatureGuard features;
    private final ObjectProvider<McpGrantAccessService> mcp;
    private final ObjectProvider<McpClientRegistry> clients;
    private final ObjectProvider<McpAccessProperties> farms;
    private final McpProposalProperties mcpProposals;
    private final DelegatedProposalRepository delegated;
    private final ObjectProvider<HumanApprovalSessionPolicy> browser;
    private final ObjectProvider<McpOAuthProperties> oauth;
    private final EntityManager entities;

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
        var origins = EnumSet.noneOf(Origin.class);
        try { actions.ensureEnabled(); features.requireCapability(farm, Capability.AI_AGENT); origins.add(Origin.INTERNAL_AGENT); }
        catch (AppException unavailable) {
            if (unavailable.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE && unavailable.getErrorCode() != ErrorCode.FEATURE_NOT_INCLUDED
                    && unavailable.getErrorCode() != ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE) throw unavailable;
        }
        var allowed = farms.getIfAvailable();
        if (mcpProposals.available() && mcp.getIfAvailable() != null && clients.getIfAvailable() != null
                && allowed != null && allowed.allowedFarms().contains(farm)) origins.add(Origin.MCP);
        if (origins.isEmpty()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Proposal sources are unavailable");
        return Set.copyOf(origins);
    }
    public Set<String> readableMcpClients() {
        var configured = oauth.getIfAvailable(); var registry = clients.getIfAvailable();
        if (configured == null || registry == null) return Set.of();
        return configured.clients().stream().map(McpOAuthProperties.Client::id)
                .filter(id -> registry.isRegistered(id) && registry.permittedScopes(id).contains("mcp.propose"))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** One ordered lock set for both actors, followed by fresh SQL and browser authority checks. */
    public AuthorizedDecision lockAndRequireOwner(Authentication authentication, UUID proposalId) {
        var sessions = browser.getIfAvailable();
        if (sessions == null) throw denied();
        var actor = sessions.require(authentication);
        var requester = delegated.requester(proposalId);
        var member = rights.member(requester.farmId(), actor.getId());
        var owner = new OwnerSnapshot(actor.getId(), member.id(), member.membershipVersion(), actor.getTokenVersion());
        rights.requireOwner(requester.farmId(), owner); // Never load the private payload for a non-Owner.
        lock(requester, actor.getId());
        entities.clear();
        sessions.require(authentication);
        rights.requireOwner(requester.farmId(), owner);
        var stored = delegated.find(requester.farmId(), proposalId, true);
        if (stored.approver() != null && !stored.approver().equals(owner))
            throw new AppException(ErrorCode.CONFLICT, "Proposal is bound to another approval session version");
        var authorized = new AuthorizedDecision(stored, owner);
        requireCurrent(authorized);
        return authorized;
    }
    public void requireCurrent(AuthorizedDecision decision) {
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
    public RequesterSnapshot requireMcpRequester(VerifiedToken token) {
        var authorizer = mcp.getIfAvailable();
        if (authorizer == null || token == null || !token.scopes().contains("mcp.propose")) throw denied();
        var authorized = authorizer.authorize(token);
        var context = authorized.context();
        var member = rights.member(context.farmId(), context.actorId());
        var snapshot = new RequesterSnapshot(Origin.MCP, context.farmId(), context.actorId(), member.id(),
                member.membershipVersion(), token.userTokenVersion(), null, token.clientId(), token.grantId());
        requireCurrent(snapshot);
        return snapshot;
    }
    public void requireCurrent(RequesterSnapshot requester) {
        rights.requireCurrent(requester);
        if (requester.origin() == Origin.INTERNAL_AGENT) {
            actions.ensureEnabled();
            features.requireCapability(requester.farmId(), Capability.AI_AGENT);
        } else {
            mcpProposals.requireAvailable();
            var registry = clients.getIfAvailable();
            var allowed = farms.getIfAvailable();
            if (mcp.getIfAvailable() == null || registry == null || allowed == null
                    || !allowed.allowedFarms().contains(requester.farmId()) || !registry.isRegistered(requester.clientId())
                    || !registry.permittedScopes(requester.clientId()).contains("mcp.propose")) throw denied();
        }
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
