package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.integration.mcp.McpSessionRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.mock.web.MockHttpServletResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Protocol/security integration on a disposable schema; no provider or external HTTP. */
class McpSessionTransportIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String ISSUER = "https://session.example.test/api/v1", CLIENT = "session-fixture";
    private static Path signingFile;
    @Autowired RSAKey signingKey;
    @Autowired McpSessionRegistry sessions;
    @MockitoBean McpAccessProperties accessProperties;
    private UUID grant;
    private final List<String> initializedIds = new ArrayList<>();

    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        signingFile = Files.createTempFile("smartcattle-session-fixture-", ".pem");
        Files.writeString(signingFile, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        properties.add("app.mcp.enabled", () -> true);
        properties.add("app.mcp.session.enabled", () -> true);
        properties.add("app.mcp.session.max-sessions", () -> 4);
        properties.add("app.mcp.session.idle-timeout", () -> "PT5S");
        properties.add("app.mcp.oauth.issuer", () -> ISSUER);
        properties.add("app.mcp.oauth.resource", () -> ISSUER + "/mcp");
        properties.add("app.mcp.oauth.signing-key-file", signingFile::toString);
        properties.add("app.mcp.oauth.key-id", () -> "session-fixture-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> CLIENT);
        properties.add("app.mcp.oauth.clients[0].name", () -> "Session fixture");
        properties.add("app.mcp.oauth.clients[0].redirect-uris[0]", () -> "https://client.example.test/callback");
        properties.add("app.mcp.oauth.clients[0].scopes[0]", () -> "mcp.read");
    }

    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc); if (signingFile != null) Files.deleteIfExists(signingFile);
    }

    @BeforeEach void grantFixture() {
        when(accessProperties.allowedFarms()).thenReturn(Set.of(actor.farm()));
        when(accessProperties.grantTtl()).thenReturn(Duration.ofDays(1));
        grant = newGrant();
    }

    @AfterEach void deleteOwnedSessions() throws Exception {
        String bearer = token(grant);
        for (String id : initializedIds) send(delete("/mcp").header("MCP-Session-Id", id), bearer);
    }

    private UUID newGrant() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,?,'mcp.read',0,now()-interval '1 second',now()+interval '1 day')
                """, id, actor.user(), actor.farm(), CLIENT);
        return id;
    }

    private String token(UUID grantId) throws Exception {
        Instant now = Instant.now();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt"))
                .keyID(signingKey.getKeyID()).build(), new JWTClaimsSet.Builder().issuer(ISSUER).audience(ISSUER + "/mcp")
                .subject(actor.user().toString()).issueTime(Date.from(now.minusSeconds(1)))
                .expirationTime(Date.from(now.plusSeconds(240))).claim("client_id", CLIENT).claim("scope", "mcp.read")
                .claim("mcp_grant_id", grantId.toString()).claim("user_token_version", 0).build());
        jwt.sign(new RSASSASigner(signingKey)); return jwt.serialize();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, String bearer) throws Exception {
        return mvc.perform(request.secure(true).header("Host", "session.example.test")
                .header("Authorization", "Bearer " + bearer).header("MCP-Protocol-Version", "2025-11-25")
                .accept("application/json", "text/event-stream")
                .with(servlet -> { servlet.setServerName("session.example.test"); servlet.setServerPort(443); return servlet; }))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse initialize(String bearer) throws Exception {
        var response = send(post("/mcp").contentType("application/json").content(json.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Map.of("protocolVersion", "2025-11-25",
                        "capabilities", Map.of(), "clientInfo", Map.of("name", "fixture", "version", "1"))))), bearer);
        if (response.getHeader("MCP-Session-Id") != null) initializedIds.add(response.getHeader("MCP-Session-Id"));
        return response;
    }

    @Test void initializationIssuesSessionAndDeleteMakesItUnusable() throws Exception {
        String bearer = token(grant); var initialized = initialize(bearer);
        assertThat(initialized.getStatus()).isEqualTo(200);
        String id = initialized.getHeader("MCP-Session-Id"); assertThat(id).isNotBlank();
        assertThat(send(delete("/mcp").header("MCP-Session-Id", id), bearer).getStatus()).isEqualTo(200);
        assertThat(send(delete("/mcp").header("MCP-Session-Id", id), bearer).getStatus()).isEqualTo(404);
        verifyNoInteractions(planner, drafts, generator);
    }

    @Test void anotherValidGrantCannotUseOrDeleteTheOriginalSession() throws Exception {
        String id = initialize(token(grant)).getHeader("MCP-Session-Id"); assertThat(id).isNotBlank();
        String replacement = token(newGrant());
        assertThat(send(delete("/mcp").header("MCP-Session-Id", id), replacement).getStatus()).isEqualTo(404);
        assertThat(send(get("/mcp").header("MCP-Session-Id", id), replacement).getStatus()).isEqualTo(404);
        assertThat(send(post("/mcp").header("MCP-Session-Id", id).contentType("application/json")
                .content("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\"}"), replacement).getStatus()).isEqualTo(404);
        assertThat(send(delete("/mcp").header("MCP-Session-Id", id), token(grant)).getStatus()).isEqualTo(200);
    }

    @Test void requestsWithoutASessionCannotReachToolsOrNotifications() throws Exception {
        String bearer = token(grant);
        for (String method : List.of("ping", "tools/list", "notifications/initialized")) {
            var response = send(post("/mcp").contentType("application/json")
                    .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 7, "method", method))), bearer);
            assertThat(response.getStatus()).as(method).isEqualTo(400);
        }
    }

    @Test void bodyBearingGetAndDeleteAreRejectedBeforeNativeSessionLookup() throws Exception {
        String bearer = token(grant);
        for (String method : List.of("GET", "DELETE")) {
            assertThat(send(request(HttpMethod.valueOf(method), "/mcp").header("MCP-Session-Id", UUID.randomUUID())
                    .content("{\"unexpected\":true}"), bearer).getStatus()).isEqualTo(400);
        }
    }

    @Test void malformedDuplicateAndWrongNodeSessionIdsCannotReachNativeReplies() throws Exception {
        String bearer = token(grant), id = initialize(bearer).getHeader("MCP-Session-Id");
        assertThat(id).isNotBlank();
        assertThat(send(delete("/mcp").header("MCP-Session-Id", id, id), bearer).getStatus()).isEqualTo(400);
        assertThat(send(delete("/mcp").header("MCP-Session-Id", id + "," + id), bearer).getStatus()).isEqualTo(400);
        for (String method : List.of("GET", "POST", "DELETE")) {
            var unknown = request(HttpMethod.valueOf(method), "/mcp").header("MCP-Session-Id", UUID.randomUUID());
            if (method.equals("POST")) unknown.contentType("application/json")
                    .content("{\"jsonrpc\":\"2.0\",\"id\":8,\"result\":{\"action\":\"accept\"}}");
            assertThat(send(unknown, bearer).getStatus()).as(method).isEqualTo(404);
        }
        assertThat(send(delete("/mcp").header("MCP-Session-Id", id), bearer).getStatus()).isEqualTo(200);
        assertThat(initialize(bearer).getStatus()).isEqualTo(200);
        verifyNoInteractions(planner, drafts, generator);
    }

    @Test void sessionCorsExposesOpaqueIdAndAllowsDeleteWithoutBrowserCredentials() throws Exception {
        var response = mvc.perform(options("/mcp").secure(true).header("Host", "session.example.test")
                .header("Origin", "https://client.example.test").header("Access-Control-Request-Method", "DELETE")
                .header("Access-Control-Request-Headers", "Authorization,MCP-Session-Id")
                .with(servlet -> { servlet.setServerName("session.example.test"); servlet.setServerPort(443); return servlet; }))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Access-Control-Allow-Methods")).contains("DELETE");
        assertThat(response.getHeader("Access-Control-Expose-Headers")).contains("MCP-Session-Id");
        assertThat(response.getHeader("Access-Control-Allow-Credentials")).isNull();
    }

    @Test void nativeCapacityIsReusedAfterDeleteAndEventuallyAfterRegistryOnlyClosure() throws Exception {
        String bearer = token(grant);
        for (int index = 0; index < 4; index++) assertThat(initialize(bearer).getStatus()).isEqualTo(200);
        assertThat(initialize(bearer).getStatus()).isEqualTo(503);
        assertThat(send(delete("/mcp").header("MCP-Session-Id", initializedIds.getFirst()), bearer).getStatus()).isEqualTo(200);
        assertThat(initialize(bearer).getStatus()).isEqualTo(200);
        // Public registry closure blocks access immediately; the native provider owns its bounded idle reclamation.
        String closed = initializedIds.getLast(); sessions.discard(closed);
        assertThat(send(delete("/mcp").header("MCP-Session-Id", closed), bearer).getStatus()).isEqualTo(404);
        assertThat(initialize(bearer).getStatus()).isEqualTo(503);
        await().pollInterval(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(16))
                .untilAsserted(() -> assertThat(initialize(bearer).getStatus()).isEqualTo(200));
        verifyNoInteractions(planner, drafts, generator);
    }
}
