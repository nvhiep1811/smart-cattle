package com.smartcattle.core_service.config;
import com.smartcattle.core_service.common.i18n.SpringMessageResolver;
import org.springframework.context.MessageSource;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.domain.mcp.service.McpClientRegistry;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.integration.approval.HumanApprovalSessionFilter;
import com.smartcattle.core_service.integration.mcp.McpCorsPolicy;
import com.smartcattle.core_service.integration.mcp.McpOAuthCodeExchangeProvider;
import com.smartcattle.core_service.integration.mcp.McpOAuthGuardedAuthorizationService;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import com.smartcattle.core_service.integration.mcp.McpOAuthRefreshEndpoint;
import com.smartcattle.core_service.integration.mcp.McpOAuthRefreshTokens;
import com.smartcattle.core_service.integration.mcp.McpSigningKeys;
import com.smartcattle.core_service.integration.mcp.McpTokenCodec;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationValidator;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.security.oauth2.server.authorization.token.DelegatingOAuth2TokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.oauth2.server.authorization.token.OAuth2AccessTokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2RefreshTokenGenerator;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.transaction.PlatformTransactionManager;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;

/** Separate human-browser/OAuth chains. The existing application REST/JWT chain stays stateless. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpOAuthConfiguration {
    @Bean RegisteredClientRepository mcpRegisteredClients(McpOAuthProperties properties) {
        var clients = properties.clients().stream().map(client -> RegisteredClient.withId(UUID.nameUUIDFromBytes(
                        ("smartcattle-mcp:" + client.id()).getBytes(StandardCharsets.UTF_8)).toString())
                .clientId(client.id()).clientName(client.name()).clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUris(uris -> client.redirectUris().forEach(uri -> uris.add(uri.toString())))
                .scopes(scopes -> {
                    scopes.addAll(client.scopes());
                    if (client.refreshEnabled()) scopes.add(McpOAuthProperties.OFFLINE_ACCESS);
                })
                .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build())
                .tokenSettings(TokenSettings.builder().authorizationCodeTimeToLive(Duration.ofMinutes(1))
                        .accessTokenTimeToLive(Duration.ofMinutes(5)).build()).build()).toList();
        return new InMemoryRegisteredClientRepository(clients);
    }
    @Bean McpClientRegistry mcpClientRegistry(RegisteredClientRepository clients) {
        return new McpClientRegistry() {
            @Override public boolean isRegistered(String clientId) { return clients.findByClientId(clientId) != null; }
            @Override public Set<String> permittedScopes(String clientId) {
                var client = clients.findByClientId(clientId);
                return client == null ? Set.of() : Set.copyOf(McpOAuthProperties.businessScopes(client.getScopes()));
            }
        };
    }
    @Bean RSAKey mcpSigningKey(McpOAuthProperties properties) { return McpSigningKeys.load(properties.signingKeyFile(), properties.keyId()); }
    @Bean JWKSource<SecurityContext> mcpSigningSource(RSAKey key) { return new ImmutableJWKSet<>(new JWKSet(key)); }
    @Bean McpTokenCodec mcpTokenCodec(RSAKey key, McpOAuthProperties properties, @Qualifier("mcpUtcClock") Clock clock) throws Exception {
        return new McpTokenCodec(key.toRSAPublicKey(), properties.issuer(), properties.resource(), clock);
    }
    @Bean AuthorizationServerSettings mcpAuthorizationSettings(McpOAuthProperties properties) {
        return AuthorizationServerSettings.builder().issuer(properties.issuer().toString()).build();
    }
    @Bean OAuth2AuthorizationService mcpAuthorizations(JdbcTemplate jdbc, RegisteredClientRepository clients,
            McpGrantRepository grants, @Qualifier("mcpUtcClock") Clock clock) {
        return new McpOAuthGuardedAuthorizationService(jdbc, clients, grants, clock);
    }
    @Bean OAuth2AuthorizationConsentService mcpNativeConsents() {
        // mcp_grants is the durable farm-specific consent. Never cache a global user/client consent to skip farm choice.
        return new OAuth2AuthorizationConsentService() {
            @Override public void save(OAuth2AuthorizationConsent consent) { }
            @Override public void remove(OAuth2AuthorizationConsent consent) { }
            @Override public OAuth2AuthorizationConsent findById(String client, String principal) { return null; }
        };
    }
    @Bean OAuth2TokenCustomizer<JwtEncodingContext> mcpTokenClaims(McpOAuthProperties properties, McpGrantRepository grants,
            McpGrantAccessService access) {
        return context -> {
            if (!OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) throw new OAuth2AuthenticationException(new OAuth2Error("unsupported_token_type"));
            String id = context.getAuthorization().getAttribute(McpOAuthGuardedAuthorizationService.GRANT);
            if (id == null) throw new OAuth2AuthenticationException(new OAuth2Error("invalid_grant"));
            var grant = grants.find(UUID.fromString(id)).orElseThrow(() -> new OAuth2AuthenticationException(new OAuth2Error("invalid_grant")));
            var scopes = AuthorizationGrantType.REFRESH_TOKEN.equals(context.getAuthorizationGrantType())
                    ? context.getAuthorizedScopes() : grant.scopes();
            try { access.authorize(new VerifiedToken(grant.id(), grant.userId(), grant.clientId(), scopes, grant.userTokenVersion())); }
            catch (AppException denied) { throw new OAuth2AuthenticationException(new OAuth2Error("invalid_grant")); }
            context.getJwsHeader().type("at+jwt");
            // Native JDBC metadata must round-trip through the security mapper's closed type allowlist.
            context.getClaims().subject(grant.userId().toString()).audience(new ArrayList<>(List.of(properties.resource().toString())))
                    .claim("client_id", grant.clientId()).claim("scope", String.join(" ", scopes.stream().sorted().toList()))
                    .claim("mcp_grant_id", grant.id().toString()).claim("user_token_version", Long.toString(grant.userTokenVersion()));
            Instant deadline = context.getClaims().build().getExpiresAt();
            if (grant.expiresAt().isBefore(deadline)) context.getClaims().expiresAt(grant.expiresAt());
        };
    }
    @Bean @Order(0) SecurityFilterChain mcpAuthorizationChain(HttpSecurity http, McpOAuthProperties properties,
            OAuth2AuthorizationService authorizations, McpGrantRepository grants, McpGrantAccessService access,
            JdbcTemplate jdbc, PlatformTransactionManager transactions, HumanApprovalSessionPolicy browser,
            McpOAuthRefreshTokens refreshTokens, RegisteredClientRepository clients, JWKSource<SecurityContext> signingSource,
            OAuth2TokenCustomizer<JwtEncodingContext> claims, @Qualifier("mcpUtcClock") Clock clock) throws Exception {
        var jwt = new JwtGenerator(new NimbusJwtEncoder(signingSource));
        jwt.setJwtCustomizer(claims);
        jwt.setClock(clock);
        boolean refreshEnabled = properties.clients().stream().anyMatch(McpOAuthProperties.Client::refreshEnabled);
        http.oauth2AuthorizationServer(server -> {
            if (refreshEnabled)
                server.tokenGenerator(new DelegatingOAuth2TokenGenerator(jwt, new OAuth2AccessTokenGenerator(), new OAuth2RefreshTokenGenerator()));
            // Native protocol matchers are method-specific; registered-client preflight must use this chain too.
            http.securityMatcher(new OrRequestMatcher(server.getEndpointsMatcher(), request ->
                    "OPTIONS".equals(request.getMethod()) && List.of("/oauth2/token", "/oauth2/jwks", "/.well-known/oauth-authorization-server")
                            .contains(path(request))));
            server.authorizationServerMetadataEndpoint(endpoint -> endpoint.authorizationServerMetadataCustomizer(builder -> {
                builder
                    .tokenEndpointAuthenticationMethods(methods -> {
                        methods.clear();
                        methods.add(ClientAuthenticationMethod.NONE.getValue());
                    })
                    .grantTypes(types -> {
                        types.clear();
                        types.add(AuthorizationGrantType.AUTHORIZATION_CODE.getValue());
                        if (refreshEnabled) types.add(AuthorizationGrantType.REFRESH_TOKEN.getValue());
                    })
                    .tlsClientCertificateBoundAccessTokens(false);
                // Optional business scopes stay explicit per client; discovery must not prompt every client for them.
                if (refreshEnabled) builder.scope("mcp.read").scope(McpOAuthProperties.OFFLINE_ACCESS);
            }));
            server.authorizationEndpoint(endpoint -> endpoint.consentPage("/mcp/consent").authenticationProviders(providers -> {
                for (var provider : providers) if (provider instanceof OAuth2AuthorizationCodeRequestAuthenticationProvider code) {
                    code.setAuthorizationConsentRequired(context -> true);
                    code.setAuthenticationValidator(context -> {
                        OAuth2AuthorizationCodeRequestAuthenticationValidator.DEFAULT_REDIRECT_URI_VALIDATOR.accept(context);
                        OAuth2AuthorizationCodeRequestAuthenticationValidator.DEFAULT_SCOPE_VALIDATOR.accept(context);
                        OAuth2AuthorizationCodeRequestAuthenticationToken request = context.getAuthentication();
                        if (request.getScopes().isEmpty() || !properties.resource().toString().equals(request.getAdditionalParameters().get("resource"))
                                || !"S256".equals(request.getAdditionalParameters().get("code_challenge_method")))
                            throw new OAuth2AuthorizationCodeRequestAuthenticationException(new OAuth2Error("invalid_request"), request);
                        if (!McpGrantDtos.validScopes(McpOAuthProperties.businessScopes(request.getScopes())))
                            throw new OAuth2AuthorizationCodeRequestAuthenticationException(new OAuth2Error("invalid_scope"), request);
                    });
                }
            }));
            server.tokenEndpoint(endpoint -> {
                var refresh = new McpOAuthRefreshEndpoint(clients, refreshTokens, jwt, refreshEnabled);
                endpoint.accessTokenRequestConverter(refresh).authenticationProvider(refresh);
                endpoint.authenticationProviders(providers -> {
                    for (int index = 0; index < providers.size(); index++)
                        if (providers.get(index) instanceof OAuth2AuthorizationCodeAuthenticationProvider nativeCode)
                            providers.set(index, new McpOAuthCodeExchangeProvider(nativeCode, authorizations, grants, access, properties,
                                    jdbc, transactions, refreshTokens));
                });
            });
        });
        http.authorizeHttpRequests(requests -> {
                    requests.requestMatchers("/.well-known/**", "/oauth2/jwks").permitAll();
                    // The token filter runs after AuthorizationFilter. Only this public grant is
                    // authenticated by its token endpoint provider instead of the native PKCE client filter.
                    requests.requestMatchers(request -> "POST".equals(request.getMethod())
                            && "/oauth2/token".equals(path(request))
                            && AuthorizationGrantType.REFRESH_TOKEN.getValue().equals(request.getParameter("grant_type"))).permitAll();
                    requests.anyRequest().authenticated();
                })
                .cors(cors -> cors.configurationSource(McpCorsPolicy.source(properties)))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new LoginUrlAuthenticationEntryPoint("/mcp/login")))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .requestCache(cache -> cache.requestCache(HumanApprovalSecurityConfiguration.browserRequestCache(true)))
                .addFilterAfter(new HumanApprovalSessionFilter(browser), SecurityContextHolderFilter.class);
        return http.build();
    }
    @Bean("mcpPageTemplates") TemplateEngine mcpPageTemplates(MessageSource messages) {
        var resolver = new ClassLoaderTemplateResolver(); resolver.setPrefix("templates/mcp/"); resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8"); resolver.setTemplateMode("HTML");
        var engine = new TemplateEngine(); engine.setTemplateResolver(resolver);
        engine.addMessageResolver(new SpringMessageResolver(messages)); return engine;
    }
    private String path(HttpServletRequest request) { return request.getRequestURI().substring(request.getContextPath().length()); }
}
