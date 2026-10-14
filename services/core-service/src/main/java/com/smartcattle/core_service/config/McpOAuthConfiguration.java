package com.smartcattle.core_service.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.service.McpBrowserSessionPolicy;
import com.smartcattle.core_service.domain.mcp.service.McpClientRegistry;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.integration.mcp.McpBrowserAuthenticationProvider;
import com.smartcattle.core_service.integration.mcp.McpCorsPolicy;
import com.smartcattle.core_service.integration.mcp.McpOAuthCodeExchangeProvider;
import com.smartcattle.core_service.integration.mcp.McpOAuthGuardedAuthorizationService;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import com.smartcattle.core_service.integration.mcp.McpSigningKeys;
import com.smartcattle.core_service.integration.mcp.McpTokenCodec;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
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
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.transaction.PlatformTransactionManager;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.io.IOException;
import java.net.URI;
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
                .scopes(scopes -> scopes.addAll(client.scopes()))
                .clientSettings(ClientSettings.builder().requireProofKey(true).requireAuthorizationConsent(true).build())
                .tokenSettings(TokenSettings.builder().authorizationCodeTimeToLive(Duration.ofMinutes(1))
                        .accessTokenTimeToLive(Duration.ofMinutes(5)).build()).build()).toList();
        return new InMemoryRegisteredClientRepository(clients);
    }
    @Bean McpClientRegistry mcpClientRegistry(RegisteredClientRepository clients) {
        return new McpClientRegistry() {
            @Override public boolean isRegistered(String clientId) { return clients.findByClientId(clientId) != null; }
            @Override public Set<String> permittedScopes(String clientId) {
                var client = clients.findByClientId(clientId); return client == null ? Set.of() : Set.copyOf(client.getScopes());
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
            try { access.authorize(new VerifiedToken(grant.id(), grant.userId(), grant.clientId(), grant.scopes(), grant.userTokenVersion())); }
            catch (AppException denied) { throw new OAuth2AuthenticationException(new OAuth2Error("invalid_grant")); }
            context.getJwsHeader().type("at+jwt");
            // Native JDBC metadata must round-trip through the security mapper's closed type allowlist.
            context.getClaims().subject(grant.userId().toString()).audience(new ArrayList<>(List.of(properties.resource().toString())))
                    .claim("client_id", grant.clientId()).claim("scope", String.join(" ", grant.scopes().stream().sorted().toList()))
                    .claim("mcp_grant_id", grant.id().toString()).claim("user_token_version", Long.toString(grant.userTokenVersion()));
            Instant deadline = context.getClaims().build().getExpiresAt();
            if (grant.expiresAt().isBefore(deadline)) context.getClaims().expiresAt(grant.expiresAt());
        };
    }
    @Bean @Order(0) SecurityFilterChain mcpAuthorizationChain(HttpSecurity http, McpOAuthProperties properties,
            OAuth2AuthorizationService authorizations, McpGrantRepository grants, McpGrantAccessService access,
            JdbcTemplate jdbc, PlatformTransactionManager transactions, McpBrowserSessionPolicy browser) throws Exception {
        http.oauth2AuthorizationServer(server -> {
            // Native protocol matchers are method-specific; registered-client preflight must use this chain too.
            http.securityMatcher(new OrRequestMatcher(server.getEndpointsMatcher(), request ->
                    "OPTIONS".equals(request.getMethod()) && List.of("/oauth2/token", "/oauth2/jwks", "/.well-known/oauth-authorization-server")
                            .contains(path(request))));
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
                    });
                }
            }));
            server.tokenEndpoint(endpoint -> endpoint.authenticationProviders(providers -> {
                for (int index = 0; index < providers.size(); index++) if (providers.get(index) instanceof OAuth2AuthorizationCodeAuthenticationProvider nativeCode)
                    providers.set(index, new McpOAuthCodeExchangeProvider(nativeCode, authorizations, grants, access, properties, jdbc, transactions));
            }));
        });
        http.authorizeHttpRequests(requests -> requests.requestMatchers("/.well-known/**", "/oauth2/jwks").permitAll().anyRequest().authenticated())
                .cors(cors -> cors.configurationSource(McpCorsPolicy.source(properties)))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new LoginUrlAuthenticationEntryPoint("/mcp/login")))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .requestCache(cache -> cache.requestCache(browserRequestCache()))
                .addFilterAfter(browserFilter(browser, properties), SecurityContextHolderFilter.class);
        return http.build();
    }
    @Bean @Order(1) SecurityFilterChain mcpBrowserChain(HttpSecurity http, McpBrowserAuthenticationProvider authentication,
            McpBrowserSessionPolicy browser, McpOAuthProperties properties) throws Exception {
        var cache = browserRequestCache();
        http.securityMatcher("/mcp/login", "/mcp/logout", "/mcp/consent", "/mcp/connections", "/mcp/connections/**", "/approvals/mcp/**")
                .authorizeHttpRequests(requests -> requests.requestMatchers("/mcp/login").permitAll().anyRequest().hasAuthority("MCP_BROWSER"))
                .authenticationProvider(authentication)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED).sessionFixation(fixation -> fixation.changeSessionId()))
                .requestCache(requests -> requests.requestCache(cache))
                .headers(headers -> headers.frameOptions(frame -> frame.deny()).contentSecurityPolicy(policy ->
                        policy.policyDirectives("default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'")))
                .formLogin(form -> form.loginPage("/mcp/login").loginProcessingUrl("/mcp/login").failureUrl("/mcp/login?error")
                        .successHandler((request, response, authenticated) -> {
                            var session = request.getSession(); session.setMaxInactiveInterval((int) properties.browserSessionTtl().toSeconds());
                            session.setAttribute("MCP_LOGIN_AT", Instant.now());
                            var saved = cache.getRequest(request, response); cache.removeRequest(request, response);
                            String target = request.getContextPath() + "/mcp/login?authenticated";
                            if (saved != null) {
                                URI uri = URI.create(saved.getRedirectUrl());
                                if (uri.getPath().equals(request.getContextPath() + "/oauth2/authorize")) target = uri.getRawPath() + "?" + uri.getRawQuery();
                                else if (uri.getRawQuery() == null && safeApprovalPath(uri.getRawPath().substring(request.getContextPath().length())))
                                    target = uri.getRawPath();
                            }
                            response.sendRedirect(target);
                        }))
                .logout(logout -> logout.logoutUrl("/mcp/logout").logoutSuccessUrl("/mcp/login").invalidateHttpSession(true))
                .addFilterBefore(browserFilter(browser, properties), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
    @Bean("mcpPageTemplates") TemplateEngine mcpPageTemplates() {
        var resolver = new ClassLoaderTemplateResolver(); resolver.setPrefix("templates/mcp/"); resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8"); resolver.setTemplateMode("HTML");
        var engine = new TemplateEngine(); engine.setTemplateResolver(resolver); return engine;
    }
    @Bean public ServletContextInitializer mcpSessionCookie() {
        return context -> {
            var cookie = context.getSessionCookieConfig();
            cookie.setName("SMARTCATTLE_MCP_SESSION"); cookie.setHttpOnly(true); cookie.setSecure(true);
            cookie.setAttribute("SameSite", "Lax");
        };
    }
    private HttpSessionRequestCache browserRequestCache() {
        var cache = new HttpSessionRequestCache();
        // Spring's default adds ?continue to the saved locator; the approval allowlist deliberately has no query.
        cache.setMatchingRequestParameterName(null);
        cache.setRequestMatcher(request -> "GET".equals(request.getMethod()) && ("/oauth2/authorize".equals(path(request))
                || request.getQueryString() == null && safeApprovalPath(path(request))));
        return cache;
    }
    private boolean safeApprovalPath(String path) {
        return path.matches("/approvals/mcp/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    }
    private OncePerRequestFilter browserFilter(McpBrowserSessionPolicy browser, McpOAuthProperties properties) {
        return new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                String path = path(request);
                response.setHeader("Cache-Control", "no-store"); response.setHeader("Referrer-Policy", "no-referrer");
                if ("/oauth2/authorize".equals(path) && !"GET".equals(request.getMethod())) { response.setStatus(403); return; }
                boolean humanRoute = path.startsWith("/mcp/") || path.startsWith("/approvals/") || "/oauth2/authorize".equals(path);
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                if (humanRoute && authentication != null) {
                    try {
                        browser.require(authentication);
                        var session = request.getSession(false);
                        if (session == null || !(session.getAttribute("MCP_LOGIN_AT") instanceof Instant loggedIn)
                                || !loggedIn.plus(properties.browserSessionTtl()).isAfter(Instant.now())) throw new AppException(ErrorCode.UNAUTHORIZED);
                    } catch (AppException denied) {
                        SecurityContextHolder.clearContext(); var session = request.getSession(false); if (session != null) session.invalidate();
                    }
                }
                chain.doFilter(request, response);
            }
        };
    }
    private String path(HttpServletRequest request) { return request.getRequestURI().substring(request.getContextPath().length()); }
}
