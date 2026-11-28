package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.mcp.NativeBrowserFixture;
import org.junit.jupiter.api.AutoClose;

import com.smartcattle.core_service.integration.mcp.McpTokenCodec;
import com.smartcattle.core_service.integration.mcp.McpRequestRateLimiter;
import com.smartcattle.core_service.integration.mcp.McpTrafficProperties;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.common.exception.ErrorCode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.common.exception.AppException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.ArrayList;
import java.util.stream.IntStream;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real Core password authentication, PostgreSQL consent/code persistence and native AS endpoints. */
@ExtendWith(OutputCaptureExtension.class)
class McpOAuthAuthorizationIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    @AutoClose private final NativeBrowserFixture browserFixture = new NativeBrowserFixture();
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String ISSUER = "https://core.example.test/api/v1";
    private static final String RESOURCE = ISSUER + "/mcp";
    private static final String CLIENT = "fixture-public-client";
    private static final String REDIRECT = "https://client.example.test/callback";
    private static final String LOOPBACK_REDIRECT = "http://127.0.0.1:6276/oauth/callback";
    private static final String VERIFIER = "fixture-verifier-long-enough-0123456789abcdef0123456789";
    private static final UUID ALLOWED_FARM = UUID.randomUUID();
    private static final UUID SECOND_FARM = UUID.randomUUID();
    private static final UUID ASSIGNEE_FARM = UUID.randomUUID();
    private static Path keyFile;
    @Autowired McpTokenCodec codec;
    @Autowired McpGrantAccessService grants;
    @Autowired OAuth2AuthorizationService authorizations;
    @Autowired ApplicationContext application;
    @Autowired StringRedisTemplate redis;
    @Autowired RegisteredClientRepository registeredClients;
    @DynamicPropertySource static void configuration(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        keyFile = Files.createTempFile("mcp-oauth-test-key-", ".pem");
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        properties.add("app.mcp.enabled", () -> "true");
        properties.add("app.mcp.access.allowed-farms", () -> ALLOWED_FARM + "," + SECOND_FARM + "," + ASSIGNEE_FARM);
        properties.add("app.mcp.traffic.user-per-minute", () -> 20);
        properties.add("app.mcp.traffic.farm-per-minute", () -> 500);
        properties.add("app.mcp.traffic.client-per-minute", () -> 1000);
        properties.add("app.mcp.oauth.issuer", () -> ISSUER);
        properties.add("app.mcp.oauth.resource", () -> RESOURCE);
        properties.add("app.mcp.oauth.signing-key-file", () -> keyFile.toString());
        properties.add("app.mcp.oauth.key-id", () -> "fixture-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> CLIENT);
        properties.add("app.mcp.oauth.clients[0].name", () -> "Fixture AI client");
        properties.add("app.mcp.oauth.clients[0].redirect-uris[0]", () -> REDIRECT);
        properties.add("app.mcp.oauth.clients[0].redirect-uris[1]", () -> LOOPBACK_REDIRECT);
        properties.add("app.mcp.oauth.clients[0].scopes[0]", () -> "mcp.read");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception { SCHEMA.drop(jdbc); if (keyFile != null) Files.deleteIfExists(keyFile); }
    record Browser(MockHttpSession session, CsrfToken csrf) { }
    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(servlet -> {
            servlet.setRemoteAddr(browserFixture.remoteAddress());
            servlet.setServerName("core.example.test"); servlet.setServerPort(443); servlet.setScheme("https"); servlet.setSecure(true);
            return servlet;
        }));
    }
    private String query(String location, String name) {
        String value = UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst(name);
        return value == null ? null : URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
    private void membershipInAllowedFarm() {
        // Keep the one-owner invariants intact: the actor joins this additional farm as a worker for MCP Read.
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE') ON CONFLICT DO NOTHING", ALLOWED_FARM, "OAuth test farm");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,?,'ACTIVE')",
                UUID.randomUUID(), ALLOWED_FARM, actor.user(), FarmRole.FIELD_WORKER.name());
    }
    private Browser login() throws Exception {
        var page = perform(get("/mcp/login")).andExpect(status().isOk()).andReturn();
        CsrfToken csrf = (CsrfToken) page.getRequest().getAttribute(CsrfToken.class.getName());
        MockHttpSession session = (MockHttpSession) page.getRequest().getSession();
        String oldId = session.getId();
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
        var result = perform(post("/mcp/login").session(session).param(csrf.getParameterName(), csrf.getToken())
                .param("username", username).param("password", "StrongPass!123"))
                .andExpect(status().is3xxRedirection()).andReturn();
        MockHttpSession authenticated = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(authenticated.getId()).isNotEqualTo(oldId);
        var current = perform(get("/mcp/login").session(authenticated)).andExpect(status().isOk()).andReturn();
        return new Browser(authenticated, (CsrfToken) current.getRequest().getAttribute(CsrfToken.class.getName()));
    }
    private String consentState(Browser browser, String resource, String method) throws Exception {
        return consentState(browser, resource, method, REDIRECT);
    }
    private String consentState(Browser browser, String resource, String method, String redirect) throws Exception {
        return consentState(browser, resource, method, redirect, "mcp.read");
    }
    private String consentState(Browser browser, String resource, String method, String redirect, String scopes) throws Exception {
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
        var response = perform(get("/oauth2/authorize").session(browser.session()).queryParam("response_type", "code")
                .queryParam("client_id", CLIENT).queryParam("redirect_uri", redirect).queryParam("scope", scopes)
                .queryParam("state", "fixture-client-state").queryParam("resource", resource)
                .queryParam("code_challenge", challenge).queryParam("code_challenge_method", method)).andReturn().getResponse();
        String location = response.getHeader("Location");
        assertThat(location).contains("/mcp/consent").doesNotContain("code=");
        return query(location, "state");
    }
    private String authorize(Browser browser, UUID farm) throws Exception {
        String state = consentState(browser, RESOURCE, "S256");
        perform(get("/mcp/consent").session(browser.session()).queryParam("state", state).queryParam("client_id", CLIENT))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("OAuth test farm")));
        var response = perform(post("/mcp/consent").session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken()).param("state", state).param("client_id", CLIENT)
                .param("farmId", farm.toString()).param("decision", "approve")).andExpect(status().is3xxRedirection()).andReturn().getResponse();
        assertThat(response.getHeader("Location")).startsWith(REDIRECT).contains("state=fixture-client-state");
        return query(response.getHeader("Location"), "code");
    }
    private String exchange(String code, String resource, int expected) throws Exception {
        var response = perform(post("/oauth2/token").contentType("application/x-www-form-urlencoded")
                .param("grant_type", "authorization_code").param("client_id", CLIENT).param("redirect_uri", REDIRECT)
                .param("code", code).param("code_verifier", VERIFIER).param("resource", resource))
                .andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).path("access_token").asString();
    }
    @Test void codeRequiresHumanFarmConsentThenIssuesOnlyAnMcpBoundTokenAndCannotReplay() throws Exception {
        membershipInAllowedFarm(); var browser = login();
        Long refreshBefore = jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id=?", Long.class, actor.user());
        String code = authorize(browser, ALLOWED_FARM);
        assertThat(code).isNotBlank();
        String accessToken = exchange(code, RESOURCE, 200);
        var binding = codec.decode(accessToken);
        assertThat(authorizations.findByToken(accessToken, OAuth2TokenType.ACCESS_TOKEN)).isNotNull();
        assertThat(binding.subject()).isEqualTo(actor.user());
        assertThat(binding.clientId()).isEqualTo(CLIENT);
        assertThat(binding.scopes()).isEqualTo(Set.of("mcp.read"));
        assertThat(jdbc.queryForObject("SELECT farm_id FROM mcp_grants WHERE id=?", UUID.class, binding.grantId())).isEqualTo(ALLOWED_FARM);
        exchange(code, RESOURCE, 400);
        assertThatThrownBy(() -> grants.authorize(binding)).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id=?", Long.class, actor.user())).isEqualTo(refreshBefore);
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void consentNeedsCsrfAndMembershipAndCannotUseApplicationBearerInsteadOfHumanLogin() throws Exception {
        membershipInAllowedFarm(); var browser = login(); String state = consentState(browser, RESOURCE, "S256");
        perform(post("/mcp/consent").session(browser.session()).param("state", state).param("client_id", CLIENT)
                .param("farmId", ALLOWED_FARM.toString()).param("decision", "approve")).andExpect(status().isForbidden());
        perform(post("/mcp/consent").session(browser.session()).param(browser.csrf().getParameterName(), browser.csrf().getToken())
                .param("state", state).param("client_id", CLIENT).param("farmId", UUID.randomUUID().toString()).param("decision", "approve"))
                .andExpect(status().isForbidden());
        perform(get("/mcp/consent").header("Authorization", actor.bearer()).queryParam("state", state).queryParam("client_id", CLIENT))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mcp_grants WHERE user_id=?", Long.class, actor.user())).isZero();
    }
    @Test void tokenExchangeRequiresTheExactResourceIndicator() throws Exception {
        membershipInAllowedFarm(); var browser = login(); String code = authorize(browser, ALLOWED_FARM);
        exchange(code, "https://other.example.test/api", 400);
        String accessToken = exchange(code, RESOURCE, 200);
        assertThat(codec.decode(accessToken).subject()).isEqualTo(actor.user());
    }
    @Test void revokedAccountVersionCannotConsentEvenWithAnExistingBrowserSession() throws Exception {
        membershipInAllowedFarm(); var browser = login(); String state = consentState(browser, RESOURCE, "S256");
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", actor.user());
        perform(get("/mcp/consent").session(browser.session()).queryParam("state", state).queryParam("client_id", CLIENT))
                .andExpect(status().is3xxRedirection());
    }
    @Test void anInventedConsentStateIsABoundedClientErrorNotAnInternalServerError() throws Exception {
        var browser = login();
        perform(get("/mcp/consent").session(browser.session()).queryParam("state", "invented-state").queryParam("client_id", CLIENT))
                .andExpect(status().isBadRequest());
    }
    @Test void browserSessionCannotAuthenticateTheExistingApplicationRestApi() throws Exception {
        var browser = login();
        mvc.perform(get("/agent/conversations/{id}", conversation).session(browser.session()))
                .andExpect(status().isUnauthorized());
    }
    @Test void browserAbsoluteExpiryDoesNotSlideWhenItIsUsed() throws Exception {
        var browser = login(); browser.session().setAttribute("MCP_LOGIN_AT", Instant.now().minusSeconds(901));
        perform(get("/mcp/consent").session(browser.session()).queryParam("state", "unused").queryParam("client_id", CLIENT))
                .andExpect(status().is3xxRedirection());
        assertThat(browser.session().isInvalid()).isTrue();
    }
    @Test void rejectionConsumesTheConsentStateWithoutIssuingAGrant() throws Exception {
        membershipInAllowedFarm(); var browser = login(); String state = consentState(browser, RESOURCE, "S256");
        var rejected = perform(post("/mcp/consent").session(browser.session())
                .param(browser.csrf().getParameterName(), browser.csrf().getToken()).param("state", state).param("client_id", CLIENT)
                .param("decision", "reject")).andExpect(status().is3xxRedirection()).andReturn().getResponse();
        assertThat(rejected.getHeader("Location")).startsWith(REDIRECT).contains("error=access_denied").doesNotContain("code=");
        perform(get("/mcp/consent").session(browser.session()).queryParam("state", state).queryParam("client_id", CLIENT))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mcp_grants WHERE user_id=?", Long.class, actor.user())).isZero();
    }
    @Test void plaintextPkceAndWrongResourceNeverReachFarmConsent() throws Exception {
        var browser = login();
        for (String method : new String[]{"plain", "S256"}) {
            var response = perform(get("/oauth2/authorize").session(browser.session()).queryParam("response_type", "code")
                    .queryParam("client_id", CLIENT).queryParam("redirect_uri", REDIRECT).queryParam("scope", "mcp.read")
                    .queryParam("state", "client-state").queryParam("resource", method.equals("plain") ? RESOURCE : RESOURCE + "-other")
                    .queryParam("code_challenge", VERIFIER).queryParam("code_challenge_method", method)).andReturn().getResponse();
            assertThat(response.getHeader("Location")).startsWith(REDIRECT).contains("error=").doesNotContain("/mcp/consent");
        }
    }
    @Test void consentIsBoundToTheHumanWhoInitiatedAuthorization() throws Exception {
        membershipInAllowedFarm(); var browser = login(); String state = consentState(browser, RESOURCE, "S256");
        actor = owner(); var another = login();
        perform(get("/mcp/consent").session(another.session()).queryParam("state", state).queryParam("client_id", CLIENT))
                .andExpect(status().isBadRequest());
    }
    @Test void duplicateConsentSubmissionsCreateExactlyOneGrant() throws Exception {
        membershipInAllowedFarm(); var browser = login(); String state = consentState(browser, RESOURCE, "S256");
        var start = new CountDownLatch(1); var pool = Executors.newFixedThreadPool(2);
        try {
            var requests = IntStream.range(0, 2).mapToObj(index -> pool.submit(() -> {
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return perform(post("/mcp/consent").session(browser.session())
                        .param(browser.csrf().getParameterName(), browser.csrf().getToken()).param("state", state).param("client_id", CLIENT)
                        .param("farmId", ALLOWED_FARM.toString()).param("decision", "approve")).andReturn().getResponse().getStatus();
            })).toList();
            start.countDown();
            assertThat(List.of(requests.get(0).get(15, TimeUnit.SECONDS), requests.get(1).get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(303, 400);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM mcp_grants WHERE user_id=?", Long.class, actor.user())).isEqualTo(1);
        } finally { start.countDown(); pool.shutdownNow(); }
    }
    @Test void simultaneousCodeExchangeIssuesOnlyOneAccessToken() throws Exception {
        membershipInAllowedFarm(); var browser = login(); String code = authorize(browser, ALLOWED_FARM);
        var start = new CountDownLatch(1); var pool = Executors.newFixedThreadPool(2);
        try {
            var requests = IntStream.range(0, 2).mapToObj(index -> pool.submit(() -> {
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return perform(post("/oauth2/token").contentType("application/x-www-form-urlencoded")
                        .param("grant_type", "authorization_code").param("client_id", CLIENT).param("redirect_uri", REDIRECT)
                        .param("code", code).param("code_verifier", VERIFIER).param("resource", RESOURCE))
                        .andReturn().getResponse().getStatus();
            })).toList();
            start.countDown();
            assertThat(List.of(requests.get(0).get(15, TimeUnit.SECONDS), requests.get(1).get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 400);
        } finally { start.countDown(); pool.shutdownNow(); }
    }
    @Test void rawUrlEncodedLoginWorksWithoutPreparsedMockParameters() throws Exception {
        var page = perform(get("/mcp/login")).andExpect(status().isOk()).andReturn();
        var csrf = (CsrfToken) page.getRequest().getAttribute(CsrfToken.class.getName());
        var session = (MockHttpSession) page.getRequest().getSession();
        String name = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
        String body = Map.of(csrf.getParameterName(), csrf.getToken(), "username", name, "password", "StrongPass!123")
                .entrySet().stream().map(pair -> URLEncoder.encode(pair.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(pair.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
        perform(post("/mcp/login").session(session).contentType("application/x-www-form-urlencoded").content(body))
                .andExpect(status().is3xxRedirection());
        var security = (SecurityContext) session.getAttribute("SPRING_SECURITY_CONTEXT");
        assertThat(security.getAuthentication().isAuthenticated()).isTrue();
        assertThat(security.getAuthentication().getName()).isEqualTo(actor.user().toString());
        perform(get("/mcp/consent").session(session).queryParam("state", "unused").queryParam("client_id", CLIENT))
                .andExpect(status().isBadRequest()); // Authenticated request, not redirected back to login.
    }
    @Test void humanPagesHaveUtf8AndARestrictiveContentSecurityPolicy() throws Exception {
        perform(get("/mcp/login")).andExpect(status().isOk()).andExpect(content().contentType("text/html;charset=UTF-8"))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("frame-ancestors 'none'")))
                .andExpect(header().stringValues("Referrer-Policy", "same-origin"));
    }
    @Test void consentPageAllowsOnlyTheSelectedRegisteredCallbackOriginInOnePolicy() throws Exception {
        membershipInAllowedFarm();
        var browser = login();
        for (var redirect : Map.of(REDIRECT, "https://client.example.test", LOOPBACK_REDIRECT, "http://127.0.0.1:6276").entrySet()) {
            String state = consentState(browser, RESOURCE, "S256", redirect.getKey());
            var response = perform(get("/mcp/consent").session(browser.session())
                    .queryParam("state", state).queryParam("client_id", CLIENT))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(response.getHeaders("Content-Security-Policy")).singleElement()
                    .satisfies(policy -> assertThat(policy.split(";\\s*"))
                            .contains("form-action 'self' " + redirect.getValue(), "frame-ancestors 'none'"));
        }
    }
    private String mcpToken() throws Exception {
        membershipInAllowedFarm(); return exchange(authorize(login(), ALLOWED_FARM), RESOURCE, 200);
    }
    private MockHttpServletRequestBuilder rpcRequest(String token, String method, Object params) {
        var request = post("/mcp").header("Host", "core.example.test").header("MCP-Protocol-Version", "2025-11-25")
                .contentType("application/json").accept("application/json", "text/event-stream")
                .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params)));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return request;
    }
    private JsonNode rpc(String token, String method, Object params) throws Exception {
        String body = perform(rpcRequest(token, method, params)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        if (body.startsWith("event:") || body.startsWith("data:"))
            body = body.lines().filter(line -> line.startsWith("data:")).map(line -> line.substring(5).strip()).collect(Collectors.joining("\n"));
        return json.readTree(body);
    }
    @Test void activeFeedLookupFiltersByFarmStatusAndLiteralSearchBeforeTheLimit() throws Exception {
        String token = mcpToken();
        String keyword = "R12% Feed " + UUID.randomUUID();
        for (int i = 0; i < 11; i++) feedType(ALLOWED_FARM, "A unrelated " + keyword.substring(10) + " " + i, "ACTIVE");
        UUID expected = feedType(ALLOWED_FARM, keyword, "ACTIVE");
        feedType(ALLOWED_FARM, keyword + " inactive", "INACTIVE");
        feedType(ALLOWED_FARM, keyword.replace("%", "x"), "ACTIVE");
        feedType(actor.farm(), keyword + " other farm", "ACTIVE");
        var result = rpc(token, "tools/call", Map.of("name", "feed_type_list",
                "arguments", Map.of("search", keyword.toLowerCase(Locale.ROOT)))).path("result");
        assertThat(result.path("isError").asBoolean()).isFalse();
        var item = result.at("/structuredContent/data/items/0");
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("id", "name", "unit");
        assertThat(item.path("id").asString()).isEqualTo(expected.toString());
        assertThat(item.path("name").asString()).isEqualTo(keyword);
        assertThat(item.path("unit").asString()).isEqualTo("kg");
        assertThat(result.at("/structuredContent/data/items").size()).isEqualTo(1);
    }
    private UUID feedType(UUID farm, String name, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status) VALUES (?,?,?,'kg',987654,?)",
                id, farm, name, status);
        return id;
    }
    @Test void oldReadGrantCannotDiscoverOrCallAssigneeLookupAndFreshOwnerConsentCan() throws Exception {
        membershipInAllowedFarm();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", ASSIGNEE_FARM, "Assignable test farm");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FARM_OWNER','ACTIVE')",
                UUID.randomUUID(), ASSIGNEE_FARM, actor.user());
        var browser = login();
        String oldRead = exchange(authorize(browser, ASSIGNEE_FARM), RESOURCE, 200);
        assertThat(rpc(oldRead, "tools/list", Map.of()).toString()).doesNotContain("work_assignee_list");
        assertThat(rpc(oldRead, "tools/call", Map.of("name", "work_assignee_list", "arguments", Map.of())).at("/result/isError").asBoolean()).isTrue();
        var original = registeredClients.findByClientId(CLIENT);
        String extraScope = "mcp.assignees.read";
        try {
            registeredClients.save(RegisteredClient.from(original).scope("mcp.propose").scope(extraScope).build());
            perform(get("/.well-known/oauth-protected-resource")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.scopes_supported.length()").value(1))
                    .andExpect(jsonPath("$.scopes_supported[0]").value("mcp.read"));
            String state = consentState(browser, RESOURCE, "S256", REDIRECT, "mcp.read mcp.propose " + extraScope);
            perform(get("/mcp/consent").session(browser.session()).queryParam("state", state).queryParam("client_id", CLIENT)
                    .header("Accept-Language", "en")).andExpect(status().isOk())
                    .andExpect(content().string(containsString("display names of assignable farm members")))
                    .andExpect(content().string(not(containsString("OAuth test farm"))));
            perform(post("/mcp/consent").session(browser.session())
                    .param(browser.csrf().getParameterName(), browser.csrf().getToken()).param("state", state).param("client_id", CLIENT)
                    .param("farmId", ALLOWED_FARM.toString()).param("decision", "approve")).andExpect(status().isForbidden());
            var approved = perform(post("/mcp/consent").session(browser.session())
                    .param(browser.csrf().getParameterName(), browser.csrf().getToken()).param("state", state).param("client_id", CLIENT)
                    .param("farmId", ASSIGNEE_FARM.toString()).param("decision", "approve"))
                    .andExpect(status().is3xxRedirection()).andReturn().getResponse();
            String scoped = exchange(query(approved.getHeader("Location"), "code"), RESOURCE, 200);
            assertThat(codec.decode(scoped).scopes()).containsExactlyInAnyOrder("mcp.read", "mcp.propose", extraScope);
            assertThat(rpc(scoped, "tools/list", Map.of()).toString()).contains("work_assignee_list");
            assertThat(rpc(oldRead, "tools/list", Map.of()).toString()).doesNotContain("work_assignee_list");
            String label = "R12 worker " + UUID.randomUUID();
            Actor worker = owner();
            UUID workerMembership = UUID.randomUUID();
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status,farm_display_name) VALUES (?,?,?,'FIELD_WORKER','ACTIVE',?)",
                    workerMembership, ASSIGNEE_FARM, worker.user(), label);
            jdbc.update("UPDATE farm_memberships SET farm_display_name=? WHERE farm_id=? AND user_id=?",
                    label, worker.farm(), worker.user());
            var result = rpc(scoped, "tools/call", Map.of("name", "work_assignee_list",
                    "arguments", Map.of("search", label))).path("result");
            assertThat(result.path("isError").asBoolean()).isFalse();
            assertThat(result.at("/structuredContent/data/items").size()).isEqualTo(1);
            var item = result.at("/structuredContent/data/items/0");
            assertThat(item.propertyNames()).containsExactlyInAnyOrder("membershipId", "displayName");
            assertThat(item.path("membershipId").asString()).isEqualTo(workerMembership.toString());
            assertThat(item.path("displayName").asString()).isEqualTo(label);
            jdbc.update("UPDATE users SET enabled=false WHERE id=?", worker.user());
            var afterDisable = rpc(scoped, "tools/call", Map.of("name", "work_assignee_list",
                    "arguments", Map.of("search", label)));
            assertThat(afterDisable.at("/result/structuredContent/data/items").isArray()).isTrue();
            assertThat(afterDisable.at("/result/structuredContent/data/items").size()).isZero();
            String loginName = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
            var byLoginName = rpc(scoped, "tools/call", Map.of("name", "work_assignee_list",
                    "arguments", Map.of("search", loginName))).at("/result/structuredContent/data/items");
            assertThat(byLoginName.isArray()).isTrue();
            assertThat(byLoginName.size()).isZero();
            jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                    ASSIGNEE_FARM, actor.user());
            assertThat(rpc(scoped, "tools/list", Map.of()).toString()).doesNotContain("work_assignee_list");
            assertThat(rpc(scoped, "tools/call", Map.of("name", "work_assignee_list", "arguments", Map.of()))
                    .at("/result/structuredContent/code").asString()).isEqualTo("FORBIDDEN");
        } finally { registeredClients.save(original); }
    }
    @Test void nativeMcpNegotiatesAndDiscoveryDoesNotExposeOwnerOrExecutionToolsToAWorker() throws Exception {
        String token = mcpToken();
        assertThat(rpc(token, "initialize", Map.of("protocolVersion", "2026-07-28", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "fixture", "version", "1"))).at("/result/protocolVersion").asString()).isEqualTo("2025-11-25");
        var result = rpc(token, "tools/list", Map.of());
        assertThat(result.at("/result/tools").valueStream().map(tool -> tool.path("name").asString()).toList())
                .containsExactlyInAnyOrder("cattle_get", "cattle_list", "cattle_growth", "cattle_history",
                        "barn_list", "barn_get", "production_batch_list", "production_batch_get",
                        "feeding_schedule_list", "feeding_schedule_get", "care_schedule_list", "care_schedule_get",
                        "vaccination_schedule_list", "vaccination_schedule_get", "work_list", "work_get",
                        "care_record_list", "care_record_get", "feeding_log_list", "feeding_log_get",
                        "vaccination_record_list", "vaccination_record_get", "fcr_summary", "stock_list", "stock_get", "feed_type_list");
        assertThat(result.toString()).doesNotContain("herd_report", "feeding_report", "health_report", "growth_report",
                "work_availability", "fattening_summary", "stock_ledger", "propose", "execute", "approve");
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void nativeMcpReadUsesOnlyTheGrantedFarmAndDoesNotAcceptScopeFromArguments() throws Exception {
        String token = mcpToken();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", UUID.randomUUID(), ALLOWED_FARM, "MCP granted barn");
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", UUID.randomUUID(), actor.farm(), "PRIVATE other farm barn");
        var response = perform(rpcRequest(token, "tools/call", Map.of("name", "barn_list", "arguments", Map.of()))
                .header("X-Farm-Id", actor.farm())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(response).contains("MCP granted barn").doesNotContain("PRIVATE other farm barn");
        assertThat(rpc(token, "tools/call", Map.of("name", "barn_list", "arguments", Map.of("farmId", actor.farm().toString())))
                .at("/result/isError").asBoolean()).isTrue();
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void nativeMcpListsPortableNamesAndPublishesFlatCattleInputSchemas() throws Exception {
        String token = mcpToken();
        var tools = rpc(token, "tools/list", Map.of()).at("/result/tools").valueStream().toList();
        var names = tools.stream().map(tool -> tool.path("name").asString()).toList();
        assertThat(names).contains("cattle_get", "cattle_growth", "cattle_history").doesNotHaveDuplicates()
                .allSatisfy(name -> assertThat(name).matches("[A-Za-z0-9_-]{1,64}"));
        var cattle = tools.stream().filter(tool -> tool.path("name").asString().equals("cattle_get")).findFirst().orElseThrow();
        assertThat(cattle.at("/inputSchema/oneOf").isMissingNode()).isTrue();
        assertThat(cattle.at("/inputSchema/properties/cattleCode/type").asString()).isEqualTo("string");
        assertThat(cattle.at("/inputSchema/properties/resourceId/type").asString()).isEqualTo("string");
        assertThat(cattle.at("/outputSchema/type").asString()).isEqualTo("object");
        assertThat(rpc(token, "tools/call", Map.of("name", "cattle_get", "arguments", Map.of()))
                .at("/result/isError").asBoolean()).isTrue();
    }
    @Test void nativeMcpReadIncludesTheProjectedResultInTextForClientsWithoutStructuredContent() throws Exception {
        String token = mcpToken();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')",
                UUID.randomUUID(), ALLOWED_FARM, "Demo barn for text");
        var result = rpc(token, "tools/call", Map.of("name", "barn_list", "arguments", Map.of())).path("result");
        String text = result.at("/content/0/text").asString();
        assertThat(text).contains("Demo barn for text");
        assertThat(json.readTree(text.substring(text.indexOf('\n') + 1))).isEqualTo(result.path("structuredContent"));
    }
    @Test void nativeMcpChecksRevocationForTheNextRequestNotJustInitialization() throws Exception {
        String token = mcpToken(); rpc(token, "tools/list", Map.of());
        jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", codec.decode(token).grantId());
        perform(rpcRequest(token, "tools/list", Map.of())).andExpect(status().isUnauthorized());
    }

    @Test void membershipCutoffPinsBrowserConsentAndMcpGrantUntilAFreshCredentialLogin() throws Exception {
        membershipInAllowedFarm();
        var oldBrowser = login();
        String oldToken = exchange(authorize(oldBrowser, ALLOWED_FARM), RESOURCE, 200);
        long origin = jdbc.queryForObject("SELECT authentication_generation FROM users WHERE id=?", Long.class, actor.user());
        assertThat(jdbc.queryForObject("SELECT authentication_generation FROM mcp_grants WHERE id=?", Long.class,
                codec.decode(oldToken).grantId())).isEqualTo(origin);
        jdbc.update("""
                UPDATE farm_memberships SET required_after_authentication_generation=?,version=version+1
                WHERE farm_id=? AND user_id=?
                """, origin, ALLOWED_FARM, actor.user());
        perform(rpcRequest(oldToken, "tools/list", Map.of())).andExpect(status().isForbidden());
        String staleState = consentState(oldBrowser, RESOURCE, "S256");
        perform(post("/mcp/consent").session(oldBrowser.session())
                .param(oldBrowser.csrf().getParameterName(), oldBrowser.csrf().getToken())
                .param("state", staleState).param("client_id", CLIENT).param("farmId", ALLOWED_FARM.toString())
                .param("decision", "approve")).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mcp_grants WHERE user_id=?", Long.class, actor.user())).isEqualTo(1);

        var freshBrowser = login();
        String freshToken = exchange(authorize(freshBrowser, ALLOWED_FARM), RESOURCE, 200);
        assertThat(jdbc.queryForObject("SELECT authentication_generation FROM mcp_grants WHERE id=?", Long.class,
                codec.decode(freshToken).grantId())).isGreaterThan(origin);
        assertThat(rpc(freshToken, "tools/list", Map.of()).path("result").isMissingNode()).isFalse();
        perform(rpcRequest(oldToken, "tools/list", Map.of())).andExpect(status().isForbidden());
        // A login on another device does not upgrade the old browser's consent origin.
        perform(post("/mcp/consent").session(oldBrowser.session())
                .param(oldBrowser.csrf().getParameterName(), oldBrowser.csrf().getToken())
                .param("state", staleState).param("client_id", CLIENT).param("farmId", ALLOWED_FARM.toString())
                .param("decision", "approve")).andExpect(status().isForbidden());
        assertThat(counter("used")).isZero();
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void applicationJwtAndBrowserCookieCannotAuthenticateMcpAndItsMetadataIsPublic() throws Exception {
        perform(rpcRequest(null, "tools/list", Map.of())).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", org.hamcrest.Matchers.containsString("resource_metadata=")));
        perform(rpcRequest(actor.bearer().substring(7), "tools/list", Map.of())).andExpect(status().isUnauthorized());
        var browser = login(); perform(rpcRequest(null, "tools/list", Map.of()).session(browser.session())).andExpect(status().isUnauthorized());
        var metadata = perform(get("/.well-known/oauth-protected-resource")).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(json.readTree(metadata.getContentAsString()).path("resource").asString()).isEqualTo(RESOURCE);
    }
    @Test void discoveryAdmitsOnlyTheImplementedPublicCodeFlowAndOneResourceMetadataParameter() throws Exception {
        perform(get("/.well-known/oauth-authorization-server")).andExpect(status().isOk())
                .andExpect(jsonPath("$.token_endpoint_auth_methods_supported.length()").value(1))
                .andExpect(jsonPath("$.token_endpoint_auth_methods_supported[0]").value("none"))
                .andExpect(jsonPath("$.grant_types_supported.length()").value(1))
                .andExpect(jsonPath("$.grant_types_supported[0]").value("authorization_code"))
                .andExpect(jsonPath("$.tls_client_certificate_bound_access_tokens").value(false));
        perform(get("/.well-known/oauth-protected-resource")).andExpect(status().isOk())
                .andExpect(jsonPath("$.tls_client_certificate_bound_access_tokens").value(false));
        perform(rpcRequest(null, "tools/list", Map.of())).andExpect(status().isUnauthorized())
                .andExpect(header().stringValues("WWW-Authenticate",
                        "Bearer resource_metadata=\"" + ISSUER + "/.well-known/oauth-protected-resource\""));
    }
    @Test void mcpAndTokenPreflightOnlyAllowExplicitRegisteredOriginsWithoutCookies() throws Exception {
        for (String route : List.of("/mcp", "/oauth2/token", "/.well-known/oauth-protected-resource")) {
            perform(options(route).header("Origin", "https://client.example.test").header("Access-Control-Request-Method", "POST")
                    .header("Access-Control-Request-Headers", "authorization,mcp-protocol-version"))
                    .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin", "https://client.example.test"))
                    .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
            perform(options(route).header("Origin", "https://evil.example.test").header("Access-Control-Request-Method", "POST"))
                    .andExpect(status().isForbidden());
        }
    }
    @Test void nativeMcpRequiresTlsAndBoundsChunkedJsonBeforeSdkParsing() throws Exception {
        String token = mcpToken();
        var insecure = rpcRequest(token, "tools/list", Map.of()).with(servlet -> {
            servlet.setSecure(false); servlet.setScheme("http"); servlet.setServerPort(80); return servlet;
        });
        mvc.perform(insecure.with(servlet -> { servlet.setServerName("core.example.test"); return servlet; }))
                .andExpect(status().isBadRequest());
        perform(rpcRequest(token, "tools/list", Map.of()).content("x".repeat(65537)).with(servlet -> {
            servlet.removeHeader("Content-Length"); return servlet;
        })).andExpect(status().is(413));
    }
    @Test void humanCanRevokeOnlyTheirOwnConnectionWithCsrfAndReplayIsSafe() throws Exception {
        membershipInAllowedFarm(); var browser = login();
        String token = exchange(authorize(browser, ALLOWED_FARM), RESOURCE, 200);
        UUID grant = codec.decode(token).grantId();
        perform(get("/mcp/connections").session(browser.session())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(CLIENT)));
        perform(post("/mcp/connections/{id}/revoke", grant).session(browser.session())).andExpect(status().isForbidden());
        rpc(token, "tools/list", Map.of()); // Missing CSRF did not revoke it.
        Actor original = actor; actor = owner(); var other = login(); actor = original;
        perform(post("/mcp/connections/{id}/revoke", grant).session(other.session())
                .param(other.csrf().getParameterName(), other.csrf().getToken())).andExpect(status().isNotFound());
        for (int attempt = 0; attempt < 2; attempt++) {
            perform(post("/mcp/connections/{id}/revoke", grant).session(browser.session())
                    .param(browser.csrf().getParameterName(), browser.csrf().getToken())).andExpect(status().isSeeOther());
        }
        perform(rpcRequest(token, "tools/list", Map.of())).andExpect(status().isUnauthorized());
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void nativeMcpThrottlesAuthenticatedTrafficWithoutCallingProviders() throws Exception {
        String token = mcpToken();
        for (int count = 0; count < 20; count++) rpc(token, "ping", Map.of());
        perform(rpcRequest(token, "ping", Map.of())).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"));
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void simultaneousFarmReadsNeverShareTenantContext() throws Exception {
        membershipInAllowedFarm();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE') ON CONFLICT DO NOTHING", SECOND_FARM, "Second OAuth farm");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')", UUID.randomUUID(), SECOND_FARM, actor.user());
        for (UUID farm : List.of(ALLOWED_FARM, SECOND_FARM))
            jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", UUID.randomUUID(), farm, "barn-" + farm);
        var browser = login();
        String first = exchange(authorize(browser, ALLOWED_FARM), RESOURCE, 200);
        String second = exchange(authorize(browser, SECOND_FARM), RESOURCE, 200);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(1);
            var futures = List.of(ALLOWED_FARM, SECOND_FARM).stream().map(farm -> pool.submit(() -> {
                ready.await();
                String token = farm.equals(ALLOWED_FARM) ? first : second;
                for (int count = 0; count < 5; count++) {
                    String response = rpc(token, "tools/call", Map.of("name", "barn_list", "arguments", Map.of())).toString();
                    assertThat(response).contains("barn-" + farm).doesNotContain("barn-" + (farm.equals(ALLOWED_FARM) ? SECOND_FARM : ALLOWED_FARM));
                }
                return true;
            })).toList();
            ready.countDown(); for (var future : futures) assertThat(future.get(15, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void nativeProtocolRetentionRemovesOnlyOldExpiredCredentialsAndKeepsGrants() throws Exception {
        String token = mcpToken(); UUID grant = codec.decode(token).grantId();
        String client = jdbc.queryForObject("SELECT registered_client_id FROM oauth2_authorization WHERE access_token_value=?", String.class, token);
        String old = "expired-fixture-" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO oauth2_authorization(id,registered_client_id,principal_name,authorization_grant_type,access_token_value,access_token_expires_at)
                VALUES (?,?,?,'authorization_code','old-fixture-credential',now()-interval '2 days')
                """, old, client, actor.user().toString());
        assertThat(application.containsBean("mcpOAuthRetention")).isTrue();
        application.getBean("mcpOAuthRetention", Runnable.class).run();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth2_authorization WHERE id=?", Long.class, old)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth2_authorization WHERE access_token_value=?", Long.class, token)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mcp_grants WHERE id=?", Long.class, grant)).isEqualTo(1);
        rpc(token, "tools/list", Map.of());
    }
    @Test void redisAdmissionEnforcesEachIdentityWindowAndDeniedCallsDoNotConsumeOtherWindows() {
        var metrics = new SimpleMeterRegistry();
        try {
            var limiter = new McpRequestRateLimiter(redis, new McpTrafficProperties(2, 3, 4), metrics);
            var ownedKeys = new ArrayList<String>();
            try {
                for (int axis = 0; axis < 3; axis++) {
                    UUID stableUser = UUID.randomUUID(), stableFarm = UUID.randomUUID(); String stableClient = "fixture-" + UUID.randomUUID();
                    int capacity = axis + 2;
                    for (int count = 0; count <= capacity; count++) {
                        var context = new Context(axis == 0 ? stableUser : UUID.randomUUID(), axis == 1 ? stableFarm : UUID.randomUUID(),
                                axis == 2 ? stableClient : "fixture-" + UUID.randomUUID(), Set.of("mcp.read"));
                        var keys = List.of("mcp:http:{mcp}:user:" + context.actorId(), "mcp:http:{mcp}:farm:" + context.farmId(), "mcp:http:{mcp}:client:" + context.clientId());
                        ownedKeys.addAll(keys);
                        if (count < capacity) limiter.check(context);
                        else {
                            assertThatThrownBy(() -> limiter.check(context)).isInstanceOfSatisfying(AppException.class,
                                    failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
                            for (int other = 0; other < 3; other++) if (other != axis)
                                assertThat(redis.opsForZSet().size(keys.get(other))).isZero();
                        }
                    }
                }
                assertThat(metrics.get("mcp.http.admission").tag("outcome", "limited").counter().count()).isEqualTo(3);
            } finally { redis.delete(ownedKeys); } // Exact UUID fixture keys only, never a global Redis scan/flush.
        } finally { metrics.close(); }
    }
    @Test void standardCaseInsensitiveBearerSchemeWorksWithoutReparsingAClientCredential() throws Exception {
        String token = mcpToken();
        var request = rpcRequest(null, "tools/list", Map.of()).header("Authorization", "bearer " + token);
        perform(request).andExpect(status().isOk());
    }
    @Test void sdkClientMetadataAndInputValidationCannotLeakIntoRuntimeLogs(CapturedOutput output) throws Exception {
        String token = mcpToken();
        rpc(token, "initialize", Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "PRIVATE_MCP_CLIENT_METADATA", "version", "1")));
        assertThat(rpc(token, "tools/call", Map.of("name", "barn_list", "arguments", Map.of("PRIVATE_MCP_INPUT_NAME", "PRIVATE_MCP_VALUE")))
                .at("/result/isError").asBoolean()).isTrue();
        assertThat(output.getAll()).doesNotContain("PRIVATE_MCP_CLIENT_METADATA", "PRIVATE_MCP_INPUT_NAME", "PRIVATE_MCP_VALUE");
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void removalOfClientScopeBlocksAnAlreadyIssuedTokenOnTheNextRequest() throws Exception {
        String token = mcpToken(); var original = registeredClients.findByClientId(CLIENT);
        try {
            registeredClients.save(RegisteredClient.from(original).scopes(scopes -> { scopes.clear(); scopes.add("mcp.propose"); }).build());
            perform(rpcRequest(token, "tools/list", Map.of())).andExpect(status().isForbidden());
        } finally { registeredClients.save(original); }
    }
    @Test void loginStatusComesFromTheVerifiedSessionNotAQueryFlag() throws Exception {
        var browser = login();
        for (String language : List.of("vi", "en")) {
            String expected = language.equals("vi") ? "Bạn đã đăng nhập" : "You are signed in";
            var anonymous = perform(get("/mcp/login").header("Accept-Language", language).queryParam("authenticated", "true"))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(anonymous.getContentAsString(StandardCharsets.UTF_8)).doesNotContain(expected);
            var authenticated = perform(get("/mcp/login").header("Accept-Language", language).session(browser.session()))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(authenticated.getContentAsString(StandardCharsets.UTF_8)).contains(expected);
        }
    }
}
