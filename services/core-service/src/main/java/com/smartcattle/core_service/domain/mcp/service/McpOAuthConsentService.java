package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Grant;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.repository.McpOAuthProtocolRepository;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.integration.mcp.McpOAuthGuardedAuthorizationService;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationConsentAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationConsentAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.MCP_ASSIGNEES_READ_SCOPE;

/** Human consent adapter over the native AS provider, not an alternative OAuth implementation. */
@Service
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpOAuthConsentService {
    public record FarmOption(UUID id, String name) { }
    public record Page(String clientId, String clientName, String state, List<String> scopes, List<FarmOption> farms,
                       URI registeredRedirect) { }
    private final OAuth2AuthorizationService authorizations;
    private final RegisteredClientRepository clients;
    private final McpGrantRepository grants;
    private final FarmMembershipRepository memberships;
    private final McpBrowserSessionPolicy browser;
    private final McpAccessProperties access;
    private final McpOAuthProperties properties;
    private final McpOAuthProtocolRepository protocol;
    private final Clock clock;
    private final OAuth2AuthorizationConsentAuthenticationProvider nativeConsent;
    private final AuthorizationServerContext serverContext;
    private final MembershipSessionAccess sessions;
    private final AuthenticatedSessionOrigins origins;
    public McpOAuthConsentService(OAuth2AuthorizationService authorizations, RegisteredClientRepository clients,
            OAuth2AuthorizationConsentService nativeConsents, McpGrantRepository grants, FarmMembershipRepository memberships,
            McpBrowserSessionPolicy browser, McpAccessProperties access, McpOAuthProperties properties,
            McpOAuthProtocolRepository protocol, @Qualifier("mcpUtcClock") Clock clock, AuthorizationServerSettings settings,
            MembershipSessionAccess sessions, AuthenticatedSessionOrigins origins) {
        this.authorizations = authorizations; this.clients = clients; this.grants = grants; this.memberships = memberships;
        this.browser = browser; this.access = access; this.properties = properties; this.protocol = protocol; this.clock = clock;
        this.nativeConsent = new OAuth2AuthorizationConsentAuthenticationProvider(clients, authorizations, nativeConsents);
        this.sessions = sessions; this.origins = origins;
        this.serverContext = new AuthorizationServerContext() {
            @Override public String getIssuer() { return settings.getIssuer(); }
            @Override public AuthorizationServerSettings getAuthorizationServerSettings() { return settings; }
        };
    }
    @Transactional(readOnly = true)
    public Page page(Authentication authentication, String clientId, String state) {
        var pending = pending(authentication, clientId, state);
        OAuth2AuthorizationRequest request = pending.getAttribute(OAuth2AuthorizationRequest.class.getName());
        var actor = browser.require(authentication);
        // Consent grants proposal scope, not operation privileges. Worker actual records remain Worker-owned.
        var farms = memberships.findByUserId(actor.getId()).stream().filter(membership -> eligible(membership, request.getScopes()))
                .limit(100).map(membership -> new FarmOption(membership.getFarm().getId(), membership.getFarm().getName())).toList();
        return new Page(clientId, clients.findByClientId(clientId).getClientName(), state,
                request.getScopes().stream().sorted().toList(), farms, URI.create(request.getRedirectUri()));
    }
    @Transactional
    public String decide(Authentication authentication, String clientId, String state, UUID farmId, boolean approve) {
        var initial = pending(authentication, clientId, state);
        protocol.lockAuthorization(initial.getId());
        var pending = pending(authentication, clientId, state); // Reload AFTER row lock; concurrent consent consumes state once.
        OAuth2AuthorizationRequest request = pending.getAttribute(OAuth2AuthorizationRequest.class.getName());
        if (!approve) {
            authorizations.remove(pending);
            return UriComponentsBuilder.fromUriString(request.getRedirectUri()).queryParam("error", "access_denied")
                    .queryParam("state", request.getState()).build().encode().toUriString();
        }
        var actor = browser.require(authentication);
        var origin = origins.from(authentication);
        sessions.lock(farmId, origin);
        var membership = farmId == null ? null : memberships.findByFarmIdAndUserId(farmId, actor.getId()).orElse(null);
        if (membership == null || !eligible(membership, request.getScopes()))
            throw new AppException(ErrorCode.FORBIDDEN);
        Instant now = clock.instant();
        var grant = new Grant(UUID.randomUUID(), actor.getId(), farmId, clientId, McpOAuthProperties.businessScopes(request.getScopes()),
                actor.getTokenVersion(), now, now.plus(access.grantTtl()), null, origin.generation());
        grants.insert(grant);
        authorizations.save(OAuth2Authorization.from(pending).attribute(McpOAuthGuardedAuthorizationService.GRANT, grant.id().toString()).build());
        var consent = new OAuth2AuthorizationConsentAuthenticationToken(request.getAuthorizationUri(), clientId,
                authentication, state, request.getScopes(), Map.of());
        var previous = AuthorizationServerContextHolder.getContext();
        OAuth2AuthorizationCodeRequestAuthenticationToken result;
        try {
            // This human endpoint is outside the native AS filter chain. Supply its operator-owned context only
            // while invoking the native provider; never infer an issuer from request headers or leak thread state.
            AuthorizationServerContextHolder.setContext(serverContext);
            result = (OAuth2AuthorizationCodeRequestAuthenticationToken) nativeConsent.authenticate(consent);
        } catch (OAuth2AuthenticationException denied) { throw invalid(); }
        finally {
            if (previous == null) AuthorizationServerContextHolder.resetContext();
            else AuthorizationServerContextHolder.setContext(previous);
        }
        return UriComponentsBuilder.fromUriString(result.getRedirectUri()).queryParam("code", result.getAuthorizationCode().getTokenValue())
                .queryParam("state", result.getState()).build().encode().toUriString();
    }
    private OAuth2Authorization pending(Authentication authentication, String clientId, String state) {
        var actor = browser.require(authentication);
        if (clientId == null || state == null || state.length() > 200) throw invalid();
        var client = clients.findByClientId(clientId);
        var pending = authorizations.findByToken(state, new OAuth2TokenType("state"));
        if (client == null || pending == null || !client.getId().equals(pending.getRegisteredClientId())
                || !actor.getId().toString().equals(pending.getPrincipalName()) || !state.equals(pending.getAttribute("state"))) throw invalid();
        String created = pending.getAttribute(McpOAuthGuardedAuthorizationService.PENDING_SINCE);
        if (created == null || !Instant.parse(created).plusSeconds(300).isAfter(clock.instant())) throw invalid();
        OAuth2AuthorizationRequest request = pending.getAttribute(OAuth2AuthorizationRequest.class.getName());
        if (request == null || !properties.resource().toString().equals(request.getAdditionalParameters().get("resource"))) throw invalid();
        return pending;
    }
    private boolean eligible(FarmMembership membership, Set<String> scopes) {
        return access.allowedFarms().contains(membership.getFarm().getId()) && membership.getStatus() == FarmMembership.Status.ACTIVE
                && membership.getFarm().getStatus() == Farm.Status.ACTIVE
                && (!scopes.contains(MCP_ASSIGNEES_READ_SCOPE) || membership.getFarmRole() == FarmRole.FARM_OWNER);
    }
    private AppException invalid() { return new AppException(ErrorCode.INVALID_INPUT); }
}
