package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.integration.mcp.McpSessionRegistry;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.ClientCapabilities;
import io.modelcontextprotocol.spec.McpSchema.ElicitResult;
import io.modelcontextprotocol.spec.McpSchema.ElicitResult.Action;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceRequest;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Native HTTPS/SDK session+URL transport. No actual providers, external browser decisions or production data. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "server.address=127.0.0.1", "APP_AGENT_ACTIONS_ENABLED=false",
        "app.proposals.delegated.creation-enabled=true", "app.proposals.delegated.decisions-enabled=true"})
class McpSessionHttpsSdkIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String CLIENT = "session-https-sdk", PASSWORD = "test-keystore-only";
    private static Path directory;
    private static int port;
    private static SSLContext trust;
    @Autowired RSAKey signingKey;
    @Autowired McpSessionRegistry sessions;
    @MockitoBean McpAccessProperties access;
    private UUID grant, subject, target;

    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { port = socket.getLocalPort(); }
        directory = Files.createTempDirectory("smartcattle-session-https-");
        Path store = directory.resolve("tls.p12"), key = directory.resolve("oauth.pem");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool");
        var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-storetype", "PKCS12",
                "-keystore", store.toString(), "-storepass", PASSWORD, "-keypass", PASSWORD, "-noprompt")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(20, TimeUnit.SECONDS)) { process.destroyForcibly(); throw new IllegalStateException("Fixture TLS generation timed out"); }
        if (process.exitValue() != 0) throw new IllegalStateException("Fixture TLS generation failed");
        var keystore = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(store)) { keystore.load(input, PASSWORD.toCharArray()); }
        var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); factory.init(keystore);
        trust = SSLContext.getInstance("TLS"); trust.init(null, factory.getTrustManagers(), null);
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        Files.writeString(key, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        properties.add("server.port", () -> 0); properties.add("server.servlet.context-path", () -> "/api/v1");
        properties.add("server.ssl.enabled", () -> false);
        properties.add("app.mcp.tls.enabled", () -> true); properties.add("app.mcp.tls.port", () -> port);
        properties.add("app.mcp.tls.key-store-file", store::toString); properties.add("app.mcp.tls.key-store-password", () -> PASSWORD);
        properties.add("app.mcp.enabled", () -> true); properties.add("app.mcp.session.enabled", () -> true);
        properties.add("app.mcp.ui.enabled", () -> true); properties.add("app.mcp.ui.url-navigation-enabled", () -> true);
        properties.add("app.mcp.proposals.write-enabled", () -> true); properties.add("app.mcp.proposals.approval-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-base-url", () -> issuer() + "/approvals/mcp");
        properties.add("app.mcp.oauth.issuer", McpSessionHttpsSdkIntegrationTest::issuer);
        properties.add("app.mcp.oauth.resource", () -> issuer() + "/mcp");
        properties.add("app.mcp.oauth.signing-key-file", key::toString); properties.add("app.mcp.oauth.key-id", () -> "session-https-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> CLIENT); properties.add("app.mcp.oauth.clients[0].name", () -> "Session SDK fixture");
        properties.add("app.mcp.oauth.clients[0].redirect-uris[0]", () -> "https://client.example.test/callback");
        properties.add("app.mcp.oauth.clients[0].scopes[0]", () -> "mcp.read"); properties.add("app.mcp.oauth.clients[0].scopes[1]", () -> "mcp.propose");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc);
        if (directory != null) {
            Files.deleteIfExists(directory.resolve("tls.p12")); Files.deleteIfExists(directory.resolve("oauth.pem")); Files.deleteIfExists(directory);
        }
    }
    private static String issuer() { return "https://127.0.0.1:" + port + "/api/v1"; }
    @BeforeEach void fixtures() throws Exception {
        when(access.allowedFarms()).thenReturn(Set.of(actor.farm())); when(access.grantTtl()).thenReturn(Duration.ofDays(1));
        subject = actor.user(); target = cattle(); grant = UUID.randomUUID();
        insertGrant();
    }
    private void insertGrant() {
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,?,'mcp.propose mcp.read',0,now()-interval '1 second',now()+interval '1 day')
                """, grant, subject, actor.farm(), CLIENT);
    }
    private String token() throws Exception {
        return token(Instant.now().plusSeconds(240));
    }
    private String token(Instant expiresAt) throws Exception {
        Instant now = Instant.now();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID(signingKey.getKeyID()).build(),
                new JWTClaimsSet.Builder().issuer(issuer()).audience(issuer() + "/mcp").subject(subject.toString())
                        .issueTime(Date.from(now.minusSeconds(1))).expirationTime(Date.from(expiresAt)).claim("client_id", CLIENT)
                        .claim("scope", "mcp.propose mcp.read").claim("mcp_grant_id", grant.toString()).claim("user_token_version", 0).build());
        jwt.sign(new RSASSASigner(signingKey)); return jwt.serialize();
    }
    private HttpClientStreamableHttpTransport transport(String bearer) {
        return transport(bearer, false);
    }
    private HttpClientStreamableHttpTransport transport(String bearer, boolean listening) {
        return HttpClientStreamableHttpTransport.builder("https://127.0.0.1:" + port).endpoint("/api/v1/mcp")
                .jsonMapper(new JacksonMcpJsonMapper(json)).openConnectionOnStartup(listening).resumableStreams(false)
                .clientBuilder(HttpClient.newBuilder().sslContext(trust).followRedirects(HttpClient.Redirect.NEVER))
                .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + bearer)).connectTimeout(Duration.ofSeconds(5)).build();
    }
    private ClientCapabilities capabilities(boolean url) {
        return ClientCapabilities.builder().elicitation(!url, url)
                .extensions(Map.of("io.modelcontextprotocol/ui", Map.of("mimeTypes", List.of("text/html;profile=mcp-app")))).build();
    }
    private JsonNode create(McpSyncClient client, String mode) {
        var arguments = Map.<String, Object>of("cattleId", target.toString(), "taskContent", "HTTPS session fixture",
                "priority", "NORMAL", "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0).toString(), "durationMinutes", 30);
        var result = client.callTool(toolRequest("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(),
                "approvalMode", mode, "arguments", arguments)));
        assertThat(result.isError()).isFalse(); return json.<JsonNode>valueToTree(result.structuredContent());
    }
    private void noDecision() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events e JOIN agent_action_proposals p ON p.id=e.proposal_id WHERE p.farm_id=? AND e.event_type='EXEC_OK'", Long.class, actor.farm())).isZero();
        verifyNoInteractions(planner, drafts, generator);
    }
    private HttpResponse<String> browser(HttpClient client, String path, Map<String, String> fields) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(issuer() + path)).timeout(Duration.ofSeconds(10));
        if (fields == null) request.GET();
        else request.header("Origin", "https://127.0.0.1:" + port).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(fields.entrySet().stream().map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8)
                        + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"))));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    private String csrf(String html) {
        var match = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(html);
        assertThat(match.find()).isTrue(); return match.group(1);
    }

    @ParameterizedTest @CsvSource({"ACCEPT,SELF", "DECLINE,SELF", "CANCEL,SELF", "ACCEPT,OWNER", "DECLINE,OWNER", "CANCEL,OWNER"})
    void actualUrlResponsesNeverBecomeSelfOrOwnerApproval(String response, String mode) throws Exception {
        if (mode.equals("OWNER")) { subject = worker().actor().user(); grant = UUID.randomUUID(); insertGrant(); }
        var opened = new AtomicInteger();
        try (var client = McpClient.sync(transport(token())).capabilities(capabilities(true)).urlElicitation(request -> {
            assertThat(request.url()).startsWith(issuer() + "/approvals/").doesNotContain("token=", "key=", "#");
            opened.incrementAndGet(); return new ElicitResult(Action.valueOf(response), null);
        }).requestTimeout(Duration.ofSeconds(20)).build()) {
            client.initialize(); var created = create(client, mode);
            var result = client.callTool(toolRequest("proposal_open_approval", Map.of("proposalId", created.path("proposalId").asString())));
            assertThat(result.isError()).isFalse(); assertThat(opened).hasValue(1);
            var view = json.<JsonNode>valueToTree(result.structuredContent());
            assertThat(view.path("approvalUrl").asString()).isEqualTo(created.path("approvalUrl").asString());
            assertThat(view.path("executed").asBoolean()).isFalse(); assertThat(view.path("status").asString()).isEqualTo("PENDING");
            noDecision();
        }
    }
    @ParameterizedTest @CsvSource({"SELF,mcp", "OWNER,delegated"})
    void nativeHumanDecisionAfterNavigationExecutesOnceAndUpdatesTheOriginalSession(String mode, String route) throws Exception {
        if (mode.equals("OWNER")) { subject = worker().actor().user(); grant = UUID.randomUUID(); insertGrant(); }
        var opened = new AtomicInteger();
        try (var client = McpClient.sync(transport(token())).capabilities(capabilities(true))
                .urlElicitation(request -> { opened.incrementAndGet(); return new ElicitResult(Action.ACCEPT, null); })
                .requestTimeout(Duration.ofSeconds(20)).build();
             var human = HttpClient.newBuilder().sslContext(trust).cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER))
                     .followRedirects(HttpClient.Redirect.NEVER).build()) {
            client.initialize(); var created = create(client, mode); String id = created.path("proposalId").asString();
            var open = toolRequest("proposal_open_approval", Map.of("proposalId", id));
            assertThat(client.callTool(open).isError()).isFalse(); assertThat(opened).hasValue(1); noDecision();
            var login = browser(human, "/approvals/login", null); assertThat(login.statusCode()).isEqualTo(200);
            String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
            assertThat(browser(human, "/approvals/login", Map.of("_csrf", csrf(login.body()), "username", username, "password", "StrongPass!123"))
                    .statusCode()).isEqualTo(302);
            String path = "/approvals/" + route + "/" + id;
            var page = browser(human, path, null); assertThat(page.statusCode()).isEqualTo(200);
            assertThat(browser(human, path + "/approve", Map.of("_csrf", "invalid")).statusCode()).isEqualTo(403);
            noDecision();
            assertThat(browser(human, path + "/approve", Map.of("_csrf", csrf(page.body()))).statusCode()).isEqualTo(303);
            assertThat(browser(human, path + "/approve", Map.of("_csrf", csrf(page.body()))).statusCode()).isEqualTo(303);
            var status = client.callTool(toolRequest("proposal_get_status", Map.of("proposalId", id)));
            assertThat(status.isError()).isFalse();
            assertThat(json.<JsonNode>valueToTree(status.structuredContent()).path("executed").asBoolean()).isTrue();
            assertThat(client.callTool(open).isError()).isFalse(); assertThat(opened).hasValue(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT created_by FROM care_schedules WHERE farm_id=?", UUID.class, actor.farm())).isEqualTo(actor.user());
            verifyNoInteractions(planner, drafts, generator);
        }
    }
    @Test void formOnlyClientKeepsALinkAndCanReadTheProtectedStaticResource() throws Exception {
        var forms = new AtomicInteger();
        try (var client = McpClient.sync(transport(token())).capabilities(capabilities(false)).elicitation(request -> {
            forms.incrementAndGet(); return new ElicitResult(Action.CANCEL, null);
        }).requestTimeout(Duration.ofSeconds(10)).build()) {
            client.initialize();
            var contents = client.readResource(ReadResourceRequest.builder("ui://smartcattle/proposal.html").build()).contents();
            assertThat(contents).hasSize(1); assertThat(((TextResourceContents) contents.getFirst()).text()).contains("connect-src 'none'");
            var created = create(client, "SELF");
            var result = client.callTool(toolRequest("proposal_open_approval", Map.of("proposalId", created.path("proposalId").asString())));
            assertThat(result.isError()).isFalse(); assertThat(forms).hasValue(0); noDecision();
        }
    }
    @ParameterizedTest @CsvSource({"revoked", "expired"})
    void openSseIsClosedOnRevocationOrExpiryWithoutAnotherToolCall(String cause) throws Exception {
        String bearer = cause.equals("expired") ? token(Instant.now().plusSeconds(8)) : token();
        var http = HttpClient.newBuilder().sslContext(trust).followRedirects(HttpClient.Redirect.NEVER).build();
        try {
            String body = json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize", "params",
                    Map.of("protocolVersion", "2025-11-25", "capabilities", Map.of(), "clientInfo", Map.of("name", "sse-fixture", "version", "1"))));
            var initialized = http.send(HttpRequest.newBuilder(URI.create(issuer() + "/mcp")).timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + bearer).header("Accept", "application/json, text/event-stream")
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(initialized.statusCode()).isEqualTo(200); String id = initialized.headers().firstValue("MCP-Session-Id").orElseThrow();
            // Complete the protocol handshake before opening the listener, as the real SDK does.
            var ready = http.send(HttpRequest.newBuilder(URI.create(issuer() + "/mcp")).timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + bearer).header("Accept", "application/json, text/event-stream")
                    .header("MCP-Protocol-Version", "2025-11-25").header("MCP-Session-Id", id)
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(
                            "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}")).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(ready.statusCode()).isEqualTo(202);
            var response = http.send(HttpRequest.newBuilder(URI.create(issuer() + "/mcp")).timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + bearer).header("Accept", "text/event-stream")
                    .header("MCP-Protocol-Version", "2025-11-25").header("MCP-Session-Id", id).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).isEqualTo(200);
            try (var executor = Executors.newSingleThreadExecutor(); var input = response.body()) {
                var ended = executor.submit(input::readAllBytes);
                if (cause.equals("revoked")) { jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", grant); sessions.sweep(); }
                ended.get(15, TimeUnit.SECONDS);
            }
            noDecision();
        } finally {
            // HttpClient.close() waits for an unfinished SSE exchange after a header timeout.
            // Abort this test-owned client rather than extending a failed test by minutes.
            http.shutdownNow();
            assertThat(http.awaitTermination(Duration.ofSeconds(5))).as("test HTTP client terminated").isTrue();
        }
    }
    @Test void unansweredUrlRequestTimesOutToALinkRatherThanAnImplicitDecision() throws Exception {
        var transport = transport(token());
        var client = McpClient.async(transport).capabilities(capabilities(true)).urlElicitation(request -> Mono.never())
                .requestTimeout(Duration.ofSeconds(20)).build();
        try {
            client.initialize().block(Duration.ofSeconds(10));
            var arguments = Map.<String, Object>of("cattleId", target.toString(), "taskContent", "Timeout fixture", "priority", "NORMAL",
                    "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0).toString(), "durationMinutes", 30);
            var createdResult = client.callTool(toolRequest("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", arguments)))
                    .block(Duration.ofSeconds(10));
            assertThat(createdResult).isNotNull(); var created = json.<JsonNode>valueToTree(createdResult.structuredContent());
            var result = client.callTool(toolRequest("proposal_open_approval", Map.of("proposalId", created.path("proposalId").asString())))
                    .block(Duration.ofSeconds(15));
            assertThat(result).isNotNull(); assertThat(result.isError()).isFalse();
            assertThat(json.<JsonNode>valueToTree(result.structuredContent()).path("approvalUrl").asString()).isEqualTo(created.path("approvalUrl").asString());
            noDecision();
        } finally { client.closeGracefully().block(Duration.ofSeconds(5)); }
    }

    @Test void threePendingUrlRequestsWithAnOpenGetDoNotStarveTheirOwnReplies() throws Exception {
        var opened = new CountDownLatch(3);
        Sinks.One<ElicitResult> decision = Sinks.one();
        var client = McpClient.async(transport(token(), true)).capabilities(capabilities(true))
                .urlElicitation(request -> { opened.countDown(); return decision.asMono(); })
                .requestTimeout(Duration.ofSeconds(20)).build();
        try {
            client.initialize().block(Duration.ofSeconds(10));
            var arguments = Map.<String, Object>of("cattleId", target.toString(), "taskContent", "Concurrent navigation fixture", "priority", "NORMAL",
                    "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0).toString(), "durationMinutes", 30);
            var createdResult = client.callTool(toolRequest("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "arguments", arguments)))
                    .block(Duration.ofSeconds(10));
            assertThat(createdResult).isNotNull(); assertThat(createdResult.isError()).isFalse();
            var created = json.<JsonNode>valueToTree(createdResult.structuredContent());
            var call = toolRequest("proposal_open_approval", Map.of("proposalId", created.path("proposalId").asString()));
            var pending = List.of(client.callTool(call).toFuture(), client.callTool(call).toFuture(), client.callTool(call).toFuture());
            assertThat(opened.await(5, TimeUnit.SECONDS)).as("three actual URL requests before any reply").isTrue();
            assertThat(decision.tryEmitValue(new ElicitResult(Action.ACCEPT, null))).isEqualTo(Sinks.EmitResult.OK);
            CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).get(5, TimeUnit.SECONDS);
            for (var future : pending) {
                var result = future.get(); assertThat(result.isError()).isFalse();
                assertThat(json.writeValueAsString(result.content())).contains("Navigation returned");
                assertThat(json.<JsonNode>valueToTree(result.structuredContent()).path("executed").asBoolean()).isFalse();
            }
            noDecision();
        } finally { decision.tryEmitValue(new ElicitResult(Action.CANCEL, null)); client.closeGracefully().block(Duration.ofSeconds(5)); }
    }

    private static CallToolRequest toolRequest(String name, Map<String, Object> arguments) {
        return CallToolRequest.builder(name).arguments(arguments).build();
    }}
