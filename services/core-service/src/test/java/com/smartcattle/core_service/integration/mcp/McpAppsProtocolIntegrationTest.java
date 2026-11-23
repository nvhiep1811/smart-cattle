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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Real SDK handlers/current authorization; browser-host interoperability has its own fixture. */
@ExtendWith(OutputCaptureExtension.class)
class McpAppsProtocolIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String ISSUER = "https://apps.example.test/api/v1", CLIENT = "apps-fixture";
    private static final String UI = "ui://smartcattle/proposal.html", MIME = "text/html;profile=mcp-app";
    private static Path signingFile;
    @Autowired RSAKey signingKey;
    @MockitoBean McpAccessProperties accessProperties;
    private UUID grant;

    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        signingFile = Files.createTempFile("smartcattle-apps-fixture-", ".pem");
        Files.writeString(signingFile, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        properties.add("app.mcp.enabled", () -> true);
        properties.add("app.mcp.session.enabled", () -> true);
        properties.add("app.mcp.ui.enabled", () -> true);
        properties.add("app.mcp.ui.url-navigation-enabled", () -> true);
        properties.add("app.mcp.proposals.write-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-base-url", () -> ISSUER + "/approvals/mcp");
        properties.add("app.mcp.oauth.issuer", () -> ISSUER);
        properties.add("app.mcp.oauth.resource", () -> ISSUER + "/mcp");
        properties.add("app.mcp.oauth.signing-key-file", signingFile::toString);
        properties.add("app.mcp.oauth.key-id", () -> "apps-fixture-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> CLIENT);
        properties.add("app.mcp.oauth.clients[0].name", () -> "Apps fixture");
        properties.add("app.mcp.oauth.clients[0].redirect-uris[0]", () -> "https://client.example.test/callback");
        properties.add("app.mcp.oauth.clients[0].scopes[0]", () -> "mcp.read");
        properties.add("app.mcp.oauth.clients[0].scopes[1]", () -> "mcp.propose");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc); if (signingFile != null) Files.deleteIfExists(signingFile);
    }
    @BeforeEach void grantFixture() {
        when(accessProperties.allowedFarms()).thenReturn(Set.of(actor.farm()));
        when(accessProperties.grantTtl()).thenReturn(Duration.ofDays(1));
        grant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,?,'mcp.propose mcp.read',0,now()-interval '1 second',now()+interval '1 day')
                """, grant, actor.user(), actor.farm(), CLIENT);
    }
    private String token(String scope) throws Exception {
        Instant now = Instant.now();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt"))
                .keyID(signingKey.getKeyID()).build(), new JWTClaimsSet.Builder().issuer(ISSUER).audience(ISSUER + "/mcp")
                .subject(actor.user().toString()).issueTime(Date.from(now.minusSeconds(1)))
                .expirationTime(Date.from(now.plusSeconds(240))).claim("client_id", CLIENT).claim("scope", scope)
                .claim("mcp_grant_id", grant.toString()).claim("user_token_version", 0).build());
        jwt.sign(new RSASSASigner(signingKey)); return jwt.serialize();
    }
    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, String bearer) throws Exception {
        var result = mvc.perform(request.secure(true).header("Host", "apps.example.test")
                .header("Authorization", "Bearer " + bearer).header("MCP-Protocol-Version", "2025-11-25")
                .accept("application/json", "text/event-stream")
                .with(servlet -> { servlet.setServerName("apps.example.test"); servlet.setServerPort(443); return servlet; })).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result.getAsyncResult(5000);
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }
    private record Client(String bearer, String session, JsonNode initialized) { }
    private Client initialize(String scope) throws Exception {
        String bearer = token(scope);
        var response = send(post("/mcp").contentType("application/json").content(json.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Map.of("protocolVersion", "2025-11-25",
                        "capabilities", Map.of("extensions", Map.of("io.modelcontextprotocol/ui", Map.of("mimeTypes", List.of(MIME)))),
                        "clientInfo", Map.of("name", "apps-fixture", "version", "1"))))), bearer);
        assertThat(response.getStatus()).isEqualTo(200);
        String session = response.getHeader("MCP-Session-Id"); assertThat(session).isNotBlank();
        assertThat(send(post("/mcp").header("MCP-Session-Id", session).contentType("application/json")
                .content("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"), bearer).getStatus()).isEqualTo(202);
        return new Client(bearer, session, json.readTree(response.getContentAsString()));
    }
    private JsonNode rpc(Client client, String method, Map<String, Object> arguments) throws Exception {
        var response = send(post("/mcp").header("MCP-Session-Id", client.session()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 3, "method", method, "params", arguments))), client.bearer());
        assertThat(response.getStatus()).isEqualTo(200);
        String body = response.getContentAsString();
        if (body.contains("data:")) body = body.lines().filter(line -> line.startsWith("data:"))
                .map(line -> line.substring(5).strip()).collect(Collectors.joining("\n"));
        return json.readTree(body);
    }
    @Test void standardNegotiationLinksProposalsToOneNativeUiResource() throws Exception {
        var client = initialize("mcp.read mcp.propose");
        assertThat(client.initialized().at("/result/capabilities/extensions/io.modelcontextprotocol~1ui/mimeTypes/0").asString()).isEqualTo(MIME);
        var resources = rpc(client, "resources/list", Map.of()).at("/result/resources");
        assertThat(resources.size()).isEqualTo(1); assertThat(resources.get(0).path("uri").asString()).isEqualTo(UI);
        var listed = rpc(client, "tools/list", Map.of()).at("/result/tools");
        var status = listed.valueStream().filter(tool -> tool.path("name").asString().equals("proposal.get_status")).findFirst().orElseThrow();
        assertThat(status.at("/_meta/ui/resourceUri").asString()).isEqualTo(UI);
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void resourceIsStaticPrivateAndHasNoExternalConnectionsOrTenantPayload() throws Exception {
        var client = initialize("mcp.read");
        var resource = rpc(client, "resources/read", Map.of("uri", UI)).at("/result/contents/0");
        assertThat(resource.path("mimeType").asString()).isEqualTo(MIME);
        assertThat(resource.path("text").asString()).contains("Content-Security-Policy", "connect-src 'none'")
                .doesNotContain(actor.user().toString(), actor.farm().toString(), client.bearer(), "cdn.", "innerHTML");
    }
    @Test void unknownResourcesAndRevokedGrantsCannotReadUi() throws Exception {
        var client = initialize("mcp.read");
        assertThat(rpc(client, "resources/read", Map.of("uri", "file:///operator.pem")).path("error").isMissingNode()).isFalse();
        jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", grant);
        assertThat(send(post("/mcp").header("MCP-Session-Id", client.session()).contentType("application/json")
                .content("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/list\"}"), client.bearer()).getStatus()).isEqualTo(401);
    }
    @Test void readOnlyGrantDoesNotDiscoverNavigationOrProposalTools() throws Exception {
        var client = initialize("mcp.read");
        var names = rpc(client, "tools/list", Map.of()).at("/result/tools").valueStream().map(tool -> tool.path("name").asString()).toList();
        assertThat(names).noneMatch(name -> name.startsWith("proposal.") || name.endsWith(".propose_create"));
    }
    @Test void malformedNativeProtocolDoesNotLogSuppliedBodyOrSessionId(CapturedOutput output) throws Exception {
        var client = initialize("mcp.read"); String marker = "fixturePrivatePayloadDoNotLog";
        var response = send(post("/mcp").header("MCP-Session-Id", client.session()).contentType("application/json")
                .content(marker), client.bearer());
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(output.getAll()).doesNotContain(marker, client.session());
        verifyNoInteractions(planner, drafts, generator);
    }
    @Test void noUrlCapabilityReturnsTheExistingApprovalLinkAndNeverApproves() throws Exception {
        var client = initialize("mcp.read mcp.propose");
        UUID cattle = UUID.fromString(call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", "APPS-" + UUID.randomUUID(), "breed", "Brahman", "sex", "FEMALE", "birthDate", "2024-01-01",
                        "source", "Fixture", "entryDate", "2026-01-01", "purchasePrice", 1000,
                        "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString());
        var created = rpc(client, "tools/call", Map.of("name", "care_schedule.propose_create", "arguments", Map.of(
                "idempotencyKey", UUID.randomUUID().toString(), "arguments", Map.of("cattleId", cattle.toString(), "taskContent", "Inspect",
                        "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(), "priority", "NORMAL", "durationMinutes", 30))))
                .at("/result/structuredContent");
        String id = created.path("proposalId").asString(); assertThat(id).isNotBlank();
        var navigation = rpc(client, "tools/call", Map.of("name", "proposal.open_approval", "arguments", Map.of("proposalId", id)));
        assertThat(navigation.at("/result/isError").asBoolean()).isFalse();
        assertThat(navigation.at("/result/structuredContent/approvalUrl").asString()).isEqualTo(created.path("approvalUrl").asString());
        assertThat(navigation.at("/result/structuredContent/status").asString()).isEqualTo("PENDING");
        assertThat(navigation.at("/result/structuredContent/executed").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("PENDING");
        verifyNoInteractions(planner, drafts, generator);
    }
}
