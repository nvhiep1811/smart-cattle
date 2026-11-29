package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Grant;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.UUID;

/** Serializes native code redemption and validates resource/current consent before signing. */
public class McpOAuthCodeExchangeProvider implements AuthenticationProvider {
    private final AuthenticationProvider nativeProvider;
    private final OAuth2AuthorizationService authorizations;
    private final McpGrantRepository grants;
    private final McpGrantAccessService access;
    private final McpOAuthProperties properties;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final McpOAuthRefreshTokens refreshTokens;
    public McpOAuthCodeExchangeProvider(AuthenticationProvider nativeProvider, OAuth2AuthorizationService authorizations,
            McpGrantRepository grants, McpGrantAccessService access, McpOAuthProperties properties, JdbcTemplate jdbc,
            PlatformTransactionManager transactions, McpOAuthRefreshTokens refreshTokens) {
        this.nativeProvider = nativeProvider; this.authorizations = authorizations; this.grants = grants;
        this.access = access; this.properties = properties; this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.refreshTokens = refreshTokens;
    }
    private record Outcome(Authentication authentication, OAuth2AuthenticationException failure) { }
    private record Redeemed(OAuth2AccessTokenAuthenticationToken response, Grant grant) { }
    @Override
    public Authentication authenticate(Authentication authentication) {
        Outcome outcome = transaction.execute(status -> {
            Redeemed redeemed;
            try { redeemed = exchange(authentication); }
            catch (OAuth2AuthenticationException failure) { return new Outcome(null, failure); }
            // Do not commit a consumed code if issuing its first refresh credential fails.
            return new Outcome(withRefresh(redeemed), null);
        });
        // Native invalid-code/replay mutations must commit, then return the protocol failure.
        if (outcome.failure() != null) throw outcome.failure();
        return outcome.authentication();
    }
    private Redeemed exchange(Authentication authentication) {
        var request = (OAuth2AuthorizationCodeAuthenticationToken) authentication;
        if (!properties.resource().toString().equals(request.getAdditionalParameters().get("resource"))) throw invalid("invalid_target");
        var initial = authorizations.findByToken(request.getCode(), new OAuth2TokenType("code"));
        if (initial == null) throw invalid("invalid_grant");
        jdbc.queryForObject("SELECT id FROM oauth2_authorization WHERE id=? FOR UPDATE", String.class, initial.getId());
        var authorization = authorizations.findById(initial.getId());
        String grantId = authorization.getAttribute(McpOAuthGuardedAuthorizationService.GRANT);
        if (grantId == null) throw invalid("invalid_grant");
        var grant = grants.find(UUID.fromString(grantId)).orElseThrow(() -> invalid("invalid_grant"));
        try { access.authorize(new VerifiedToken(grant.id(), grant.userId(), grant.clientId(), grant.scopes(), grant.userTokenVersion())); }
        catch (AppException denied) { throw invalid("invalid_grant"); }
        return new Redeemed((OAuth2AccessTokenAuthenticationToken) nativeProvider.authenticate(authentication), grant);
    }

    private OAuth2AccessTokenAuthenticationToken withRefresh(Redeemed redeemed) {
        var response = redeemed.response();
        var token = response.getAccessToken();
        if (!token.getScopes().contains(McpOAuthProperties.OFFLINE_ACCESS)) return response;
        var accessToken = new OAuth2AccessToken(token.getTokenType(), token.getTokenValue(), token.getIssuedAt(),
                token.getExpiresAt(), redeemed.grant().scopes());
        return new OAuth2AccessTokenAuthenticationToken(response.getRegisteredClient(), (Authentication) response.getPrincipal(),
                accessToken, refreshTokens.issue(redeemed.grant()), response.getAdditionalParameters());
    }
    @Override public boolean supports(Class<?> authentication) { return OAuth2AuthorizationCodeAuthenticationToken.class.equals(authentication); }
    private OAuth2AuthenticationException invalid(String code) { return new OAuth2AuthenticationException(new OAuth2Error(code)); }
}
