package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Authorized;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

import static com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.MCP_ASSIGNEES_READ_SCOPE;

/** Current-rights gate, NOT a token decoder or a replacement for domain authorization at dispatch/commit. */
@Service
@ConditionalOnProperty(prefix = "app.mcp", name = "enabled", havingValue = "true")
public class McpGrantAccessService {
    private final McpGrantRepository grants;
    private final UserRepository users;
    private final FarmMembershipRepository memberships;
    private final McpAccessProperties properties;
    private final McpClientRegistry clients;
    private final Clock clock;
    private final MembershipSessionAccess sessions;
    public McpGrantAccessService(McpGrantRepository grants, UserRepository users, FarmMembershipRepository memberships,
            McpAccessProperties properties, McpClientRegistry clients, @Qualifier("mcpUtcClock") Clock clock,
            MembershipSessionAccess sessions) {
        this.grants = grants; this.users = users; this.memberships = memberships;
        this.properties = properties; this.clients = clients; this.clock = clock; this.sessions = sessions;
    }
    @Transactional(readOnly = true)
    public Authorized authorize(VerifiedToken token) {
        if (token == null || token.subject() == null || token.clientId() == null
                || !McpGrantDtos.validScopes(token.scopes())) throw denied(ErrorCode.UNAUTHORIZED);
        var grant = grants.find(token.grantId()).orElseThrow(() -> denied(ErrorCode.UNAUTHORIZED));
        if (grant.revokedAt() != null || !grant.expiresAt().isAfter(clock.instant())
                || grant.createdAt().isAfter(clock.instant()) || !grant.userId().equals(token.subject())
                || !grant.clientId().equals(token.clientId()) || !clients.isRegistered(grant.clientId())
                || !grant.scopes().containsAll(token.scopes()) || grant.userTokenVersion() != token.userTokenVersion())
            throw denied(ErrorCode.UNAUTHORIZED);
        if (!clients.permittedScopes(grant.clientId()).containsAll(token.scopes())
                || !properties.allowedFarms().contains(grant.farmId())) throw denied(ErrorCode.FORBIDDEN);
        var user = users.findById(grant.userId()).orElseThrow(() -> denied(ErrorCode.UNAUTHORIZED));
        if (!user.isEnabled() || !user.isEmailVerified() || user.getTokenVersion() != grant.userTokenVersion())
            throw denied(ErrorCode.UNAUTHORIZED);
        var membership = memberships.findByFarmIdAndUserId(grant.farmId(), grant.userId())
                .orElseThrow(() -> denied(ErrorCode.FORBIDDEN));
        if (membership.getStatus() != FarmMembership.Status.ACTIVE || membership.getFarm().getStatus() != Farm.Status.ACTIVE)
            throw denied(ErrorCode.FORBIDDEN);
        var origin = new AuthenticationOrigin(grant.userId(), grant.userTokenVersion(), grant.authenticationGeneration());
        sessions.require(grant.farmId(), origin);
        return new Authorized(user, new Context(user.getId(), grant.farmId(), grant.clientId(), token.scopes()), grant.expiresAt(), origin);
    }

    @Transactional(readOnly = true)
    public void requireRefreshable(VerifiedToken token) {
        var authorized = authorize(token);
        if (token.scopes().contains(MCP_ASSIGNEES_READ_SCOPE)
                && memberships.findByFarmIdAndUserId(authorized.context().farmId(), token.subject())
                        .filter(membership -> membership.getFarmRole() == FarmRole.FARM_OWNER).isEmpty())
            throw denied(ErrorCode.FORBIDDEN);
    }

    private AppException denied(ErrorCode code) { return new AppException(code); }
}
