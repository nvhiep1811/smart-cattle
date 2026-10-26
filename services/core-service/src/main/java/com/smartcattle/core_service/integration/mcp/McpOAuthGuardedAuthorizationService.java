package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.util.UUID;

/** Native protocol persistence with one-way consent revocation when AS invalidates an issued token. */
public class McpOAuthGuardedAuthorizationService implements OAuth2AuthorizationService {
    public static final String GRANT = "smartcattle.mcp.grant";
    public static final String PENDING_SINCE = "smartcattle.mcp.pending_since";
    private final JdbcOAuth2AuthorizationService delegate;
    private final McpGrantRepository grants;
    private final Clock clock;
    public McpOAuthGuardedAuthorizationService(JdbcTemplate jdbc, RegisteredClientRepository clients,
                                              McpGrantRepository grants, Clock clock) {
        this.delegate = new JdbcOAuth2AuthorizationService(jdbc, clients); this.grants = grants; this.clock = clock;
    }
    @Override @Transactional public void save(OAuth2Authorization authorization) {
        if (authorization.getAttribute("state") != null && authorization.getAttribute(PENDING_SINCE) == null)
            authorization = OAuth2Authorization.from(authorization).attribute(PENDING_SINCE, clock.instant().toString()).build();
        if (authorization.getAccessToken() != null && authorization.getAccessToken().isInvalidated()) revokeGrant(authorization);
        delegate.save(authorization);
    }
    @Override @Transactional public void remove(OAuth2Authorization authorization) {
        revokeGrant(authorization); delegate.remove(authorization);
    }
    @Override public OAuth2Authorization findById(String id) { return delegate.findById(id); }
    @Override public OAuth2Authorization findByToken(String token, OAuth2TokenType type) { return delegate.findByToken(token, type); }
    private void revokeGrant(OAuth2Authorization authorization) {
        String value = authorization.getAttribute(GRANT);
        if (value == null) return;
        grants.find(UUID.fromString(value)).ifPresent(grant -> grants.revoke(grant.id(), grant.userId(), clock.instant()));
    }
}
