package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.mcp.NativeBrowserFixture;
import org.junit.jupiter.api.AutoClose;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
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
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Real HTTPS and official SDK; fake fixture signing key, no mocked MCP adapter/authorization/transport. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "server.address=127.0.0.1", "app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=false",
        "app.proposals.delegated.creation-enabled=true", "app.proposals.delegated.decisions-enabled=true"})
class McpDelegatedHttpsSdkIntegrationTest extends DelegatedProposalTestDatabase {
    @AutoClose private final NativeBrowserFixture browserFixture = new NativeBrowserFixture();
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String CLIENT = "delegated-https-sdk", PASSWORD = "fixture-keystore-only";
    private static Path directory;
    private static int port;
    private static SSLContext trust;
    @Autowired RSAKey signingKey;
    @MockitoBean McpAccessProperties access;
    Worker worker;
    UUID target, grant;
    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { port = socket.getLocalPort(); }
        directory = Files.createTempDirectory("smartcattle-delegated-sdk-");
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
        properties.add("app.mcp.enabled", () -> true); properties.add("app.mcp.proposals.write-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-base-url", () -> issuer() + "/approvals/mcp");
        properties.add("app.mcp.oauth.issuer", McpDelegatedHttpsSdkIntegrationTest::issuer);
        properties.add("app.mcp.oauth.resource", () -> issuer() + "/mcp");
        properties.add("app.mcp.oauth.signing-key-file", key::toString); properties.add("app.mcp.oauth.key-id", () -> "delegated-sdk-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> CLIENT); properties.add("app.mcp.oauth.clients[0].name", () -> "Fixture SDK");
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
        worker = worker(); target = cattle(); grant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,?,'mcp.propose mcp.read',0,now(),now()+interval '1 day')
                """, grant, worker.actor().user(), actor.farm(), CLIENT);
    }
    private String token(Instant expiry, String client) throws Exception {
        return token(expiry, client, worker.actor().user());
    }
    private String token(Instant expiry, String client, UUID subject) throws Exception {
        Instant now = Instant.now();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(new JOSEObjectType("at+jwt")).keyID(signingKey.getKeyID()).build(),
                new JWTClaimsSet.Builder().issuer(issuer()).audience(issuer() + "/mcp").subject(subject.toString())
                        .issueTime(Date.from(now.minusSeconds(1))).expirationTime(Date.from(expiry)).claim("client_id", client)
                        .claim("scope", "mcp.propose mcp.read").claim("mcp_grant_id", grant.toString()).claim("user_token_version", 0).build());
        jwt.sign(new RSASSASigner(signingKey)); return jwt.serialize();
    }
    private HttpClientStreamableHttpTransport transport(String bearer) {
        return HttpClientStreamableHttpTransport.builder("https://127.0.0.1:" + port).endpoint("/api/v1/mcp")
                .jsonMapper(new JacksonMcpJsonMapper(json)).openConnectionOnStartup(false).resumableStreams(false)
                .clientBuilder(browserFixture.transportBuilder(trust))
                .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + bearer)).connectTimeout(Duration.ofSeconds(5)).build();
    }
    private HttpResponse<String> browser(HttpClient client, String path, Map<String, String> fields) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(issuer() + path)).timeout(Duration.ofSeconds(10));
        if (fields == null) request.GET();
        else request.header("Origin", "https://127.0.0.1:" + port).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(fields.entrySet().stream().map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)
                        + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"))));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    private String csrf(String html) {
        var match = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(html);
        assertThat(match.find()).isTrue(); return match.group(1);
    }
    @Test void sdkWorkerProposalRequiresNativeOwnerApprovalAndStatusReplaysWithoutProviderOrQuota() throws Exception {
        try (var client = McpClient.sync(transport(token(Instant.now().plusSeconds(240), CLIENT))).requestTimeout(Duration.ofSeconds(10)).build()) {
            assertThat(client.initialize().protocolVersion()).isEqualTo("2025-11-25");
            assertThat(client.listTools().tools()).extracting(Tool::name).contains("care_schedule_propose_create", "sale_plan_propose_create", "proposal_get_status")
                    .doesNotContain("herd_report", "feeding_report", "proposal_confirm", "proposal_execute");
            var args = Map.<String, Object>of("cattleId", target.toString(), "taskContent", "SDK native approval", "priority", "NORMAL",
                    "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0).toString(), "durationMinutes", 30);
            var call = toolRequest("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "OWNER", "arguments", args));
            var created = client.callTool(call); assertThat(created.isError()).isFalse();
            JsonNode proposal = json.valueToTree(created.structuredContent()); String id = proposal.path("proposalId").asString();
            assertThat(proposal.path("approvalUrl").asString()).isEqualTo(issuer() + "/approvals/delegated/" + id);
            assertThat(json.valueToTree(client.callTool(call).structuredContent()).path("proposalId").asString()).isEqualTo(id);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
            var cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
            var ownerBrowser = browserFixture.browser(trust, cookies);
            var login = browser(ownerBrowser, "/approvals/login", null); assertThat(login.statusCode()).isEqualTo(200);
            String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
            assertThat(browser(ownerBrowser, "/approvals/login", Map.of("_csrf", csrf(login.body()), "username", username, "password", "StrongPass!123")).statusCode()).isEqualTo(302);
            var page = browser(ownerBrowser, "/approvals/delegated/" + id, null); assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.body()).doesNotContain("9000000", worker.conversation().toString());
            assertThat(browser(ownerBrowser, "/approvals/delegated/" + id + "/approve", Map.of("_csrf", csrf(page.body()))).statusCode()).isEqualTo(303);
            var status = client.callTool(toolRequest("proposal_get_status", Map.of("proposalId", id))); assertThat(status.isError()).isFalse();
            assertThat(json.valueToTree(status.structuredContent()).path("executed").asBoolean()).isTrue();
            assertThat(jdbc.queryForObject("SELECT created_by FROM care_schedules WHERE farm_id=?", UUID.class, actor.farm())).isEqualTo(actor.user());
            assertThat(client.callTool(toolRequest("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "owner", "arguments", args))).isError()).isTrue();
            var oversized = Map.of("cattleId", target.toString(), "taskContent", "x".repeat(9000), "priority", "NORMAL", "scheduledAt", LocalDateTime.now().plusDays(6).toString(), "durationMinutes", 30);
            assertThat(client.callTool(toolRequest("care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "OWNER", "arguments", oversized))).isError()).isTrue();
            jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", grant);
            assertThatThrownBy(client::listTools).isInstanceOf(RuntimeException.class);
        }
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void unsignedExpiredAndForeignClientBearersCannotInitializeSdk() throws Exception {
        for (String bearer : new String[]{"invalid", token(Instant.now().minusSeconds(1), CLIENT), token(Instant.now().plusSeconds(240), "foreign-client")})
            try (var client = McpClient.sync(transport(bearer)).requestTimeout(Duration.ofSeconds(5)).build()) {
                assertThatThrownBy(client::initialize).isInstanceOf(RuntimeException.class);
            }
    }
    @Test void sdkDecimalIngressRetainsCentsThroughNativeApprovalAndExecution() throws Exception {
        try (var client = McpClient.sync(transport(token(Instant.now().plusSeconds(240), CLIENT))).requestTimeout(Duration.ofSeconds(10)).build()) {
            client.initialize();
            var item = new LinkedHashMap<String, Object>(Map.of("cattleId", target.toString(), "preparationStatus", "PLANNED",
                    "expectedPricePerKg", new BigDecimal("100000000000000.01")));
            var args = Map.<String, Object>of("name", "SDK exact cents", "expectedSaleDate", LocalDate.now().plusDays(5).toString(), "items", List.of(item));
            String key = UUID.randomUUID().toString();
            var request = toolRequest("sale_plan_propose_create", Map.of("idempotencyKey", key, "approvalMode", "OWNER", "arguments", args));
            var created = client.callTool(request); assertThat(created.isError()).isFalse();
            String id = json.valueToTree(created.structuredContent()).path("proposalId").asString();
            assertThat(jdbc.queryForObject("SELECT (proposed_changes#>>'{items,0,expectedPricePerKg}')::numeric FROM agent_action_proposals WHERE id=?",
                    BigDecimal.class, UUID.fromString(id))).isEqualByComparingTo("100000000000000.01");
            item.put("expectedPricePerKg", new BigDecimal("100000000000000.0100"));
            assertThat(json.valueToTree(client.callTool(request).structuredContent()).path("proposalId").asString()).isEqualTo(id);
            item.put("expectedPricePerKg", new BigDecimal("100000000000000.02"));
            var conflict = client.callTool(request); assertThat(conflict.isError()).isTrue();
            assertThat(json.valueToTree(conflict.structuredContent()).path("code").asString()).isEqualTo("CONFLICT");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class, actor.farm())).isZero();
            var ownerBrowser = browserFixture.browser(trust, new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER));
            var login = browser(ownerBrowser, "/approvals/login", null);
            String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
            assertThat(browser(ownerBrowser, "/approvals/login", Map.of("_csrf", csrf(login.body()), "username", username, "password", "StrongPass!123")).statusCode()).isEqualTo(302);
            var preview = browser(ownerBrowser, "/approvals/delegated/" + id, null);
            assertThat(preview.statusCode()).isEqualTo(200);
            assertThat(preview.body()).contains("100000000000000.01");
            for (int replay = 0; replay < 2; replay++)
                assertThat(browser(ownerBrowser, "/approvals/delegated/" + id + "/approve", Map.of("_csrf", csrf(preview.body()))).statusCode()).isEqualTo(303);
            assertThat(jdbc.queryForObject("SELECT expected_price_per_kg FROM sale_plan_items WHERE farm_id=?", BigDecimal.class, actor.farm()))
                    .isEqualByComparingTo("100000000000000.01");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
        }
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void selfSdkPreviewAndExecutionRetainTheSameOriginalPrice() throws Exception {
        grant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,?,'mcp.propose mcp.read',0,now(),now()+interval '1 day')
                """, grant, actor.user(), actor.farm(), CLIENT);
        try (var client = McpClient.sync(transport(token(Instant.now().plusSeconds(240), CLIENT, actor.user())))
                .requestTimeout(Duration.ofSeconds(10)).build()) {
            client.initialize();
            var args = Map.<String, Object>of("name", "SELF exact cents", "expectedSaleDate", LocalDate.now().plusDays(5).toString(),
                    "items", List.of(Map.of("cattleId", target.toString(), "preparationStatus", "PLANNED",
                            "expectedPricePerKg", new BigDecimal("100000000000000.01"))));
            var request = toolRequest("sale_plan_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "SELF", "arguments", args));
            var created = client.callTool(request); assertThat(created.isError()).isFalse();
            String id = json.valueToTree(created.structuredContent()).path("proposalId").asString();
            var ownerBrowser = browserFixture.browser(trust, new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER));
            var login = browser(ownerBrowser, "/mcp/login", null);
            String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
            assertThat(browser(ownerBrowser, "/mcp/login", Map.of("_csrf", csrf(login.body()), "username", username, "password", "StrongPass!123")).statusCode()).isEqualTo(302);
            var preview = browser(ownerBrowser, "/approvals/mcp/" + id, null);
            assertThat(preview.statusCode()).isEqualTo(200);
            assertThat(preview.body()).contains("100000000000000.01");
            for (int replay = 0; replay < 2; replay++)
                assertThat(browser(ownerBrowser, "/approvals/mcp/" + id + "/approve", Map.of("_csrf", csrf(preview.body()))).statusCode()).isEqualTo(303);
            assertThat(jdbc.queryForObject("SELECT expected_price_per_kg FROM sale_plan_items WHERE farm_id=?", BigDecimal.class, actor.farm()))
                    .isEqualByComparingTo("100000000000000.01");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
        }
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }

    @ParameterizedTest @ValueSource(strings = {"care.record", "feeding.log", "vaccination.record"})
    void sdkOperationalRecordReadsRemainScopedAndExcludePrivateFields(String name) throws Exception {
        UUID id = operationalRecord(name);
        String wireName = name.replace('.', '_');
        try (var client = McpClient.sync(transport(token(Instant.now().plusSeconds(240), CLIENT)))
                .requestTimeout(Duration.ofSeconds(10)).build()) {
            client.initialize();
            assertThat(client.listTools().tools()).extracting(Tool::name).contains(wireName + "_get", wireName + "_list");
            var result = client.callTool(toolRequest(wireName + "_get", Map.of("resourceId", id.toString())));
            assertThat(result.isError()).isFalse();
            var detail = json.valueToTree(result.structuredContent());
            assertThat(detail.at("/data/id").asString()).isEqualTo(id.toString());
            var listed = client.callTool(toolRequest(wireName + "_list", Map.of()));
            assertThat(listed.isError()).isFalse();
            var page = json.valueToTree(listed.structuredContent());
            assertThat(page.at("/data/items/0/id").asString()).isEqualTo(id.toString());
            for (JsonNode view : List.of(detail, page)) assertThat(view.toString())
                    .doesNotContain("PRIVATE_", "unitPrice", "costAmount", "createdBy", "executionSessionId", "reaction", "\"note\"");
            assertThat(client.callTool(toolRequest(wireName + "_get", Map.of("resourceId", UUID.randomUUID().toString()))).isError()).isTrue();
            jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", grant);
            assertThatThrownBy(client::listTools).isInstanceOf(RuntimeException.class);
        }
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cattle_history", "growth_report", "fcr_summary", "work_availability"})
    void sdkReportingReadsPreserveRoleDiscoveryProjectionAndIndependentGrantRevocation(String name) throws Exception {
        Map<String, Object> arguments = reportingArguments(name);
        if ("fcr_summary".equals(name)) {
            int updated = jdbc.update("""
                    UPDATE owner_plan_terms
                    SET policy_snapshot=jsonb_set(policy_snapshot,'{capabilities}',
                        CASE WHEN policy_snapshot->'capabilities' @> '["FCR_REPORT"]'::jsonb
                        THEN policy_snapshot->'capabilities'
                        ELSE (policy_snapshot->'capabilities') || '["FCR_REPORT"]'::jsonb END)
                    WHERE owner_user_id=? AND price_vnd=0 AND converted_at IS NULL
                    """, actor.user());
            assertThat(updated).isEqualTo(1);
        }
        UUID workerGrant = grant;
        String workerBearer = token(Instant.now().plusSeconds(240), CLIENT);

        // Consent bindings are immutable: create an independent Owner grant, never rebind the Worker row.
        UUID ownerGrant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,?,'mcp.propose mcp.read',0,now(),now()+interval '1 day')
                """, ownerGrant, actor.user(), actor.farm(), CLIENT);
        grant = ownerGrant;
        String ownerBearer = token(Instant.now().plusSeconds(240), CLIENT, actor.user());

        try (var workerClient = McpClient.sync(transport(workerBearer)).requestTimeout(Duration.ofSeconds(10)).build();
             var ownerClient = McpClient.sync(transport(ownerBearer)).requestTimeout(Duration.ofSeconds(10)).build()) {
            workerClient.initialize();
            ownerClient.initialize();
            assertThat(workerClient.listTools().tools()).extracting(Tool::name)
                    .contains("cattle_history", "fcr_summary").doesNotContain("growth_report", "work_availability");
            assertThat(ownerClient.listTools().tools()).extracting(Tool::name)
                    .contains("cattle_history", "growth_report", "fcr_summary", "work_availability");

            var request = toolRequest(name, arguments);
            var ownerCall = ownerClient.callTool(request);
            assertThat(ownerCall.isError()).isFalse();
            JsonNode ownerResult = json.valueToTree(ownerCall.structuredContent());
            assertReportingProjection(name, ownerResult, arguments);
            if (Set.of("cattle_history", "fcr_summary").contains(name)) {
                var workerCall = workerClient.callTool(request);
                assertThat(workerCall.isError()).isFalse();
                JsonNode workerResult = json.valueToTree(workerCall.structuredContent());
                assertThat(workerResult.path("data")).isEqualTo(ownerResult.path("data"));
                assertReportingProjection(name, workerResult, arguments);
            }
            if ("growth_report".equals(name)) {
                // Optional target is exercised above; omission must still return the farm-wide report.
                var unfiltered = ownerClient.callTool(toolRequest(name,
                        Map.of("from", arguments.get("from"), "to", arguments.get("to"))));
                assertThat(unfiltered.isError()).isFalse();
                JsonNode farmReport = json.valueToTree(unfiltered.structuredContent());
                assertThat(farmReport.at("/data/measurements/page/totalElements").asLong()).isEqualTo(13);
                assertThat(farmReport.at("/data/measurements/items").size()).isEqualTo(10);
                assertReportingPrivacy(farmReport);
            }

            var memberRead = toolRequest("cattle_history", Map.of("resourceId", target.toString()));
            jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", workerGrant);
            assertThatThrownBy(workerClient::listTools).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> workerClient.callTool(memberRead)).isInstanceOf(RuntimeException.class);
            assertThat(ownerClient.callTool(request).isError()).isFalse();
            assertThat(jdbc.queryForObject("SELECT user_id FROM mcp_grants WHERE id=?", UUID.class, workerGrant))
                    .isEqualTo(worker.actor().user());
            assertThat(jdbc.queryForObject("SELECT user_id FROM mcp_grants WHERE id=?", UUID.class, ownerGrant))
                    .isEqualTo(actor.user());
            jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", ownerGrant);
            assertThatThrownBy(ownerClient::listTools).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> ownerClient.callTool(request)).isInstanceOf(RuntimeException.class);
        }
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        verifyNoInteractions(planner, drafts, generator);
    }

    @ParameterizedTest
    @ValueSource(strings = {"growth_record", "cattle_movement"})
    void sdkCattleSelfDiscoveryEnforcesRoleAndClosedApprovalMode(String name) throws Exception {
        String workerBearer = token(Instant.now().plusSeconds(240), CLIENT);
        UUID workerGrant = grant;
        grant = insertCattleOwnerGrant();
        Map<String, Object> arguments = cattleSelfArguments(name);
        CattleSdkEffects before = cattleSdkEffects();
        try (var workerClient = McpClient.sync(transport(workerBearer)).requestTimeout(Duration.ofSeconds(10)).build();
             var ownerClient = McpClient.sync(transport(token(Instant.now().plusSeconds(240), CLIENT, actor.user())))
                     .requestTimeout(Duration.ofSeconds(10)).build()) {
            workerClient.initialize();
            ownerClient.initialize();
            assertThat(workerClient.listTools().tools()).extracting(Tool::name)
                    .doesNotContain("growth_record_propose_create", "cattle_movement_propose_create");
            List<Tool> ownerTools = ownerClient.listTools().tools();
            assertThat(ownerTools).extracting(Tool::name)
                    .contains("growth_record_propose_create", "cattle_movement_propose_create");
            Tool tool = ownerTools.stream().filter(candidate -> candidate.name().equals(name + "_propose_create"))
                    .findFirst().orElseThrow();
            JsonNode schema = json.valueToTree(tool.inputSchema());
            assertThat(schema.path("additionalProperties").asBoolean(true)).isFalse();
            assertThat(schema.at("/properties/arguments/additionalProperties").asBoolean(true)).isFalse();
            assertThat(schema.at("/properties/approvalMode/enum")).isEqualTo(json.readTree("[\"SELF\"]"));
            assertThat(schema.at("/properties/arguments/properties").propertyNames())
                    .doesNotContain("executionBasis", "execution_basis", "fromBarnId", "movementCount", "farmId", "actorId");

            // An accidental OWNER route or permissive extra-field parser must fail at the real SDK boundary.
            var ownerMode = ownerClient.callTool(toolRequest(name + "_propose_create", Map.of(
                    "idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "OWNER", "arguments", arguments)));
            assertThat(ownerMode.isError()).isTrue();
            // Native SDK schema rejection can happen before our adapter's structured error mapping.
            var injected = new LinkedHashMap<>(arguments);
            injected.put("executionBasis", Map.of("fromBarnId", UUID.randomUUID().toString()));
            assertThat(ownerClient.callTool(toolRequest(name + "_propose_create", Map.of(
                    "idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "SELF", "arguments", injected))).isError()).isTrue();
            assertThat(ownerClient.callTool(toolRequest(name + "_propose_create", Map.of(
                    "idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "SELF", "arguments", arguments,
                    "farmId", actor.farm().toString()))).isError()).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=? AND origin='MCP'",
                    Long.class, actor.farm())).isZero();

            var workerCall = workerClient.callTool(toolRequest(name + "_propose_create", Map.of(
                    "idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "SELF", "arguments", arguments)));
            // Both cattle commands are owner-only: a non-visible tool is rejected before adapter dispatch.
            assertThat(workerCall.isError()).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=? AND origin='MCP'",
                    Long.class, actor.farm())).isZero();
            assertThat(jdbc.queryForObject("SELECT user_id FROM mcp_grants WHERE id=?", UUID.class, workerGrant))
                    .isEqualTo(worker.actor().user());
            assertThat(jdbc.queryForObject("SELECT user_id FROM mcp_grants WHERE id=?", UUID.class, grant)).isEqualTo(actor.user());
            assertThat(cattleSdkEffects()).isEqualTo(before);
        }
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        verifyNoInteractions(planner, drafts, generator);
    }

    @ParameterizedTest
    @ValueSource(strings = {"growth_record", "cattle_movement"})
    void sdkCattleSelfApprovalRetainsOriginalPayloadAndReplaysSingleDomainReceipt(String name) throws Exception {
        grant = insertCattleOwnerGrant();
        Map<String, Object> arguments = cattleSelfArguments(name);
        UUID changedDestination = "cattle_movement".equals(name) ? cattleSdkBarn("Changed destination") : null;
        UUID source = jdbc.queryForObject("SELECT barn_id FROM cattle WHERE farm_id=? AND id=?", UUID.class, actor.farm(), target);
        CattleSdkEffects before = cattleSdkEffects();
        var request = toolRequest(name + "_propose_create", Map.of(
                "idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "SELF", "arguments", arguments));
        if ("growth_record".equals(name))
            assertThat(json.writeValueAsString(request)).contains("\"weightKg\":234.567").doesNotContain("\"weightKg\":\"234.567\"");
        try (var client = McpClient.sync(transport(token(Instant.now().plusSeconds(240), CLIENT, actor.user())))
                     .requestTimeout(Duration.ofSeconds(10)).build();
             var ownerBrowser = browserFixture.browser(trust, new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER))) {
            client.initialize();
            var created = client.callTool(request);
            assertThat(created.isError()).isFalse();
            JsonNode proposed = json.valueToTree(created.structuredContent());
            String id = proposed.path("proposalId").asString();
            assertThat(proposed.path("toolName").asString()).isEqualTo(name + ".create");
            assertThat(proposed.path("approvalMode").asString()).isEqualTo("SELF");
            assertThat(proposed.path("approvalUrl").asString()).isEqualTo(issuer() + "/approvals/mcp/" + id);
            assertThat(proposed.path("executed").asBoolean()).isFalse();
            assertThat(proposed.path("expiresAt").asString()).isNotBlank();
            Map<String, Object> immutable = jdbc.queryForMap("""
                    SELECT expires_at,proposed_changes::text,execution_basis::text,mcp_grant_id
                    FROM agent_action_proposals WHERE id=?::uuid
                    """, id);
            assertThat(immutable.get("mcp_grant_id")).isEqualTo(grant);
            if ("growth_record".equals(name)) {
                assertThat(jdbc.queryForObject("SELECT (proposed_changes->>'weightKg')::numeric FROM agent_action_proposals WHERE id=?::uuid",
                        BigDecimal.class, id)).isEqualByComparingTo("234.567");
            } else {
                JsonNode basis = json.readTree((String) immutable.get("execution_basis"));
                assertThat(basis.path("fromBarnId").asString()).isEqualTo(source.toString());
                assertThat(basis.path("movementCount").asLong()).isEqualTo(1);
            }
            var identical = client.callTool(request);
            assertThat(identical.isError()).isFalse();
            assertThat(json.<JsonNode>valueToTree(identical.structuredContent())).isEqualTo(proposed);
            var changed = new LinkedHashMap<>(arguments);
            if ("growth_record".equals(name)) changed.put("weightKg", new BigDecimal("234.568"));
            else changed.put("toBarnId", changedDestination.toString());
            var conflict = client.callTool(toolRequest(name + "_propose_create", Map.of(
                    "idempotencyKey", request.arguments().get("idempotencyKey"), "approvalMode", "SELF", "arguments", changed)));
            assertThat(conflict.isError()).isTrue();
            assertThat(json.valueToTree(conflict.structuredContent()).path("code").asString()).isEqualTo("CONFLICT");
            assertThat(cattleSdkEffects()).isEqualTo(before);
            loginCattleOwnerBrowser(ownerBrowser);
            var preview = browser(ownerBrowser, "/approvals/mcp/" + id, null);
            assertThat(preview.statusCode()).isEqualTo(200);
            if ("growth_record".equals(name)) assertThat(preview.body()).contains("234.567", "measuredAt");
            else assertThat(preview.body()).contains(source.toString(), arguments.get("toBarnId").toString());
            assertThat(cattleSdkEffects()).isEqualTo(before);

            // Deliberately discard the first approval ACK: SDK replay must recover the committed receipt.
            browser(ownerBrowser, "/approvals/mcp/" + id + "/approve", Map.of("_csrf", csrf(preview.body())));
            var recoveredCall = client.callTool(request);
            assertThat(recoveredCall.isError()).isFalse();
            JsonNode recovered = json.valueToTree(recoveredCall.structuredContent());
            assertThat(recovered.path("proposalId").asString()).isEqualTo(id);
            assertThat(recovered.path("expiresAt")).isEqualTo(proposed.path("expiresAt"));
            assertThat(recovered.path("executed").asBoolean()).isTrue();
            assertThat(recovered.path("executionStatus").asString()).isEqualTo("SUCCEEDED");
            assertThat(browser(ownerBrowser, "/approvals/mcp/" + id + "/approve",
                    Map.of("_csrf", csrf(preview.body()))).statusCode()).isEqualTo(303);
            var status = client.callTool(toolRequest("proposal_get_status", Map.of("proposalId", id)));
            assertThat(status.isError()).isFalse();
            assertThat(json.<JsonNode>valueToTree(status.structuredContent())).isEqualTo(recovered);
            var replay = client.callTool(request);
            assertThat(replay.isError()).isFalse();
            assertThat(json.<JsonNode>valueToTree(replay.structuredContent())).isEqualTo(recovered);

            boolean growth = "growth_record".equals(name);
            assertThat(cattleSdkEffects()).isEqualTo(new CattleSdkEffects(
                    before.growth() + (growth ? 1 : 0), before.movements() + (growth ? 0 : 1),
                    before.receipts() + 1, before.audit() + 1, before.sync() + 1));
            UUID resultId = UUID.fromString(recovered.at("/result/resourceId").asString());
            String route = "/cattle/" + target + (growth ? "/growth-records" : "/movements");
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM cattle_command_receipts
                    WHERE farm_id=? AND user_id=? AND method='POST' AND route=? AND command_key=? AND response->>'id'=?
                    """, Long.class, actor.farm(), actor.user(), route, "agent-proposal:" + id, resultId.toString())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_audit_logs WHERE farm_id=? AND cattle_id=? AND actor_id=? AND action=?",
                    Long.class, actor.farm(), target, actor.user(), growth ? "GROWTH" : "MOVEMENT")).isEqualTo(growth ? 1 : 2);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM sync_change_logs WHERE farm_id=? AND entity_type=? AND entity_id=? AND changed_by=?
                    AND operation='UPSERT' AND payload->>?=?
                    """, Long.class, actor.farm(), growth ? "GROWTH_RECORD" : "CATTLE", growth ? resultId : target,
                    actor.user(), growth ? "weightKg" : "barnId", growth ? "234.567" : arguments.get("toBarnId").toString())).isEqualTo(1);
            if (growth) {
                assertThat(jdbc.queryForObject("SELECT weight_kg FROM growth_records WHERE farm_id=? AND id=? AND cattle_id=? AND created_by=?",
                        BigDecimal.class, actor.farm(), resultId, target, actor.user())).isEqualByComparingTo("234.567");
            } else {
                assertThat(jdbc.queryForObject("SELECT barn_id FROM cattle WHERE farm_id=? AND id=?", UUID.class, actor.farm(), target))
                        .isEqualTo(UUID.fromString(arguments.get("toBarnId").toString()));
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM cattle_movement_records
                        WHERE farm_id=? AND id=? AND cattle_id=? AND from_barn_id=? AND to_barn_id=? AND created_by=?
                        """, Long.class, actor.farm(), resultId, target, source,
                        UUID.fromString(arguments.get("toBarnId").toString()), actor.user())).isEqualTo(1);
            }
            for (String event : List.of("CONFIRM", "EXEC_OK"))
                assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type=?",
                        Long.class, id, event)).isEqualTo(1);
            assertThat(jdbc.queryForMap("""
                    SELECT expires_at,proposed_changes::text,execution_basis::text,mcp_grant_id
                    FROM agent_action_proposals WHERE id=?::uuid
                    """, id)).isEqualTo(immutable);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=? AND origin='MCP'",
                    Long.class, actor.farm())).isEqualTo(1);
        }
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        verifyNoInteractions(planner, drafts, generator);
    }

    @ParameterizedTest
    @ValueSource(strings = {"growth_record", "cattle_movement"})
    void sdkCattleSelfOriginalGrantRevocationDeniesStatusReplayAndBrowserApproval(String name) throws Exception {
        grant = insertCattleOwnerGrant();
        UUID originalGrant = grant;
        Map<String, Object> arguments = cattleSelfArguments(name);
        CattleSdkEffects before = cattleSdkEffects();
        var request = toolRequest(name + "_propose_create", Map.of(
                "idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "SELF", "arguments", arguments));
        try (var original = McpClient.sync(transport(token(Instant.now().plusSeconds(240), CLIENT, actor.user())))
                     .requestTimeout(Duration.ofSeconds(10)).build();
             var ownerBrowser = browserFixture.browser(trust, new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER))) {
            original.initialize();
            var created = original.callTool(request);
            assertThat(created.isError()).isFalse();
            JsonNode proposal = json.valueToTree(created.structuredContent());
            String id = proposal.path("proposalId").asString();
            var statusRequest = toolRequest("proposal_get_status", Map.of("proposalId", id));
            loginCattleOwnerBrowser(ownerBrowser);
            var preview = browser(ownerBrowser, "/approvals/mcp/" + id, null);
            assertThat(preview.statusCode()).isEqualTo(200);
            grant = insertCattleOwnerGrant();
            try (var replacement = McpClient.sync(transport(token(Instant.now().plusSeconds(240), CLIENT, actor.user())))
                    .requestTimeout(Duration.ofSeconds(10)).build()) {
                replacement.initialize();
                var beforeRevocation = replacement.callTool(statusRequest);
                assertThat(beforeRevocation.isError()).isFalse();
                assertThat(json.<JsonNode>valueToTree(beforeRevocation.structuredContent())).isEqualTo(proposal);
                jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", originalGrant);
                assertThatThrownBy(original::listTools).isInstanceOf(RuntimeException.class);
                assertThatThrownBy(() -> original.callTool(statusRequest)).isInstanceOf(RuntimeException.class);
                assertThatThrownBy(() -> original.callTool(request)).isInstanceOf(RuntimeException.class);
                assertThat(replacement.listTools().tools()).extracting(Tool::name).contains(name + "_propose_create");
                for (CallToolRequest denied : List.of(statusRequest, request)) {
                    var result = replacement.callTool(denied);
                    assertThat(result.isError()).isTrue();
                    assertThat(json.valueToTree(result.structuredContent()).path("code").asString()).isEqualTo("FORBIDDEN");
                }
                assertThat(browser(ownerBrowser, "/approvals/mcp/" + id, null).statusCode()).isEqualTo(403);
                assertThat(browser(ownerBrowser, "/approvals/mcp/" + id + "/approve",
                        Map.of("_csrf", csrf(preview.body()))).statusCode()).isEqualTo(403);
                assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id))
                        .isEqualTo("NOT_EXECUTED");
                assertThat(jdbc.queryForObject("SELECT mcp_grant_id FROM agent_action_proposals WHERE id=?::uuid", UUID.class, id))
                        .isEqualTo(originalGrant);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type IN ('CONFIRM','EXEC_OK')",
                        Long.class, id)).isZero();
                assertThat(cattleSdkEffects()).isEqualTo(before);
            }
        }
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        verifyNoInteractions(planner, drafts, generator);
    }

    private UUID insertCattleOwnerGrant() {
        UUID ownerGrant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,?,'mcp.propose mcp.read',0,now(),now()+interval '1 day')
                """, ownerGrant, actor.user(), actor.farm(), CLIENT);
        return ownerGrant;
    }

    private Map<String, Object> cattleSelfArguments(String name) throws Exception {
        LocalDate entry = jdbc.queryForObject("SELECT entry_date FROM cattle_intake_records WHERE farm_id=? AND cattle_id=?",
                LocalDate.class, actor.farm(), target);
        if ("growth_record".equals(name)) {
            // Raw numeric JSON, not a quoted decimal or a value rounded by a fixture builder.
            return json.readValue("""
                    {"cattleId":"%s","measuredAt":"%s","weightKg":234.567,"note":"Synthetic scale observation"}
                    """.formatted(target, entry.atTime(8, 0)), new TypeReference<Map<String, Object>>() { });
        }
        UUID source = cattleSdkBarn("Source"), destination = cattleSdkBarn("Destination");
        call(as(post("/cattle/" + target + "/movements"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("toBarnId", source, "movedAt", entry.atTime(6, 0), "reason", "Synthetic fixture placement"), 201);
        return Map.of("cattleId", target.toString(), "toBarnId", destination.toString(),
                "movedAt", entry.atTime(8, 0).toString(), "reason", "Synthetic barn reassignment");
    }

    private UUID cattleSdkBarn(String label) throws Exception {
        return UUID.fromString(call(as(post("/barns"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("name", "SDK " + label + " " + UUID.randomUUID(), "capacity", 30), 201).at("/data/id").asString());
    }

    private void loginCattleOwnerBrowser(HttpClient ownerBrowser) throws Exception {
        var login = browser(ownerBrowser, "/mcp/login", null);
        assertThat(login.statusCode()).isEqualTo(200);
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
        assertThat(browser(ownerBrowser, "/mcp/login", Map.of("_csrf", csrf(login.body()), "username", username,
                "password", "StrongPass!123")).statusCode()).isEqualTo(302);
    }

    private record CattleSdkEffects(long growth, long movements, long receipts, long audit, long sync) { }

    private CattleSdkEffects cattleSdkEffects() {
        return new CattleSdkEffects(
                jdbc.queryForObject("SELECT count(*) FROM growth_records WHERE farm_id=? AND cattle_id=?", Long.class, actor.farm(), target),
                jdbc.queryForObject("SELECT count(*) FROM cattle_movement_records WHERE farm_id=? AND cattle_id=?", Long.class, actor.farm(), target),
                jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, actor.farm()),
                jdbc.queryForObject("SELECT count(*) FROM cattle_audit_logs WHERE farm_id=? AND cattle_id=?", Long.class, actor.farm(), target),
                jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Long.class, actor.farm()));
    }

    private Map<String, Object> reportingArguments(String name) throws Exception {
        LocalDate entry = jdbc.queryForObject("SELECT entry_date FROM cattle_intake_records WHERE farm_id=? AND cattle_id=?",
                LocalDate.class, actor.farm(), target);
        jdbc.update("UPDATE cattle_intake_records SET source='PRIVATE_SUPPLIER' WHERE farm_id=? AND cattle_id=?", actor.farm(), target);
        jdbc.update("UPDATE cattle SET note='PRIVATE_NOTE' WHERE farm_id=? AND id=?", actor.farm(), target);
        if (Set.of("cattle_history", "growth_report").contains(name)) {
            for (int i = 0; i < 12; i++) {
                call(as(post("/cattle/" + target + "/growth-records"), actor).header("Idempotency-Key", UUID.randomUUID()),
                        Map.of("measuredAt", entry.atTime(8, 0).plusMinutes(i), "weightKg", 201 + i, "note", "PRIVATE_NOTE"), 201);
            }
        }
        return switch (name) {
            case "cattle_history" -> {
                UUID barn = UUID.randomUUID();
                jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                        barn, actor.farm(), "SDK history barn " + barn);
                call(as(post("/cattle/" + target + "/movements"), actor).header("Idempotency-Key", UUID.randomUUID()),
                        Map.of("toBarnId", barn, "movedAt", entry.atTime(6, 0), "reason", "PRIVATE_MOVEMENT_REASON"), 201);
                yield Map.of("resourceId", target.toString());
            }
            case "growth_report" -> {
                UUID other = UUID.fromString(call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                        Map.of("code", "SDK-GR-" + UUID.randomUUID().toString().substring(0, 8), "breed", "Brahman", "sex", "FEMALE",
                                "source", "PRIVATE_OTHER_SUPPLIER", "birthDate", entry.minusYears(2), "entryDate", entry,
                                "purchasePrice", 9000000, "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString());
                call(as(post("/cattle/" + other + "/growth-records"), actor).header("Idempotency-Key", UUID.randomUUID()),
                        Map.of("measuredAt", entry.atTime(9, 0), "weightKg", 999, "note", "PRIVATE_OTHER_NOTE"), 201);
                yield Map.of("from", entry.toString(), "to", entry.plusDays(1).toString(), "resourceId", target.toString());
            }
            case "fcr_summary" -> {
                UUID batch = UUID.randomUUID();
                jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,status,note) VALUES (?,?,?,?,'ACTIVE','PRIVATE_NOTE')",
                        batch, actor.farm(), "SDK FCR batch " + batch, entry);
                yield Map.of("resourceId", batch.toString(), "from", entry + "T12:34:56", "to", entry.plusDays(1) + "T12:34:56");
            }
            case "work_availability" -> {
                LocalDate day = LocalDate.now().plusDays(5);
                String from = day + "T08:00:00", to = day + "T09:00:00";
                jdbc.update("UPDATE farm_memberships SET farm_display_name='PRIVATE_MEMBER_NAME' WHERE id=?", worker.membership());
                // A real legacy task without a time plan must stay UNVERIFIED, never silently AVAILABLE.
                jdbc.update("""
                        INSERT INTO work_tasks(id,farm_id,title,priority,status,scheduled_at,due_at,assigned_membership_id,created_by)
                        VALUES (?,?,'PRIVATE_TASK_NOTE','NORMAL','PLANNED',?::timestamp,?::timestamp,?,?)
                        """, UUID.randomUUID(), actor.farm(), from, to, worker.membership(), actor.user());
                yield Map.of("from", from, "to", to);
            }
            default -> throw new IllegalArgumentException("Unsupported reporting fixture");
        };
    }

    private void assertReportingProjection(String name, JsonNode result, Map<String, Object> arguments) {
        assertThat(result.path("toolName").asString()).isEqualTo(name);
        assertReportingPrivacy(result);
        JsonNode data = result.path("data");
        switch (name) {
            case "cattle_history" -> {
                assertThat(data.path("items").size()).isEqualTo(10);
                assertThat(data.at("/page/size").asInt()).isEqualTo(10);
                assertThat(data.at("/page/totalElements").asLong()).isEqualTo(14);
                assertThat(data.at("/items/0/type").asString()).isEqualTo("INTAKE");
                assertThat(data.at("/items/0/details/initialWeightKg").decimalValue()).isEqualByComparingTo("200");
                assertThat(data.at("/items/1/type").asString()).isEqualTo("MOVEMENT");
                assertThat(data.at("/items/2/type").asString()).isEqualTo("GROWTH");
                assertThat(data.at("/items/2/details").has("adgKgPerDay")).isTrue();
                assertThat(data.at("/items/2/details/adgKgPerDay").isNull()).isTrue();
                assertThat(result.at("/sources/0/resourceId").asString()).isEqualTo(target.toString());
            }
            case "growth_report" -> {
                assertThat(data.path("from").asString()).isEqualTo(arguments.get("from"));
                assertThat(data.path("to").asString()).isEqualTo(arguments.get("to"));
                assertThat(data.at("/measurements/page/totalElements").asLong()).isEqualTo(12);
                assertThat(data.at("/measurements/page/size").asInt()).isEqualTo(10);
                assertThat(data.at("/measurements/items").size()).isEqualTo(10);
                for (JsonNode measurement : data.at("/measurements/items")) {
                    assertThat(measurement.path("cattleId").asString()).isEqualTo(target.toString());
                    assertThat(measurement.has("adgKgPerDay")).isTrue();
                    assertThat(measurement.path("adgKgPerDay").isNull()).isTrue();
                }
                assertThat(data.at("/measurements/items/0/weightKg").decimalValue()).isEqualByComparingTo("201");
            }
            case "fcr_summary" -> {
                assertThat(data.propertyNames()).containsExactlyInAnyOrder("fcr", "totalFeedKg", "totalGainKg", "reasons");
                for (String field : List.of("fcr", "totalFeedKg", "totalGainKg")) {
                    assertThat(data.has(field)).isTrue();
                    assertThat(data.path(field).isNull()).isTrue();
                }
                assertThat(data.path("reasons").isArray()).isTrue();
                assertThat(data.path("reasons").toString()).contains("NO_CATTLE", "NO_FEED_DATA", "FEED_NOT_CONFIRMED");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM feed_completeness_confirmations WHERE farm_id=?",
                        Integer.class, actor.farm())).isZero();
            }
            case "work_availability" -> {
                assertThat(data.at("/page/size").asInt()).isEqualTo(10);
                assertThat(data.at("/page/totalElements").asLong()).isEqualTo(2);
                boolean found = false;
                for (JsonNode member : data.path("items")) {
                    if (!worker.membership().toString().equals(member.path("membershipId").asString())) continue;
                    found = true;
                    assertThat(member.path("state").asString()).isEqualTo("UNVERIFIED");
                    assertThat(member.path("availabilityVerified").asBoolean()).isFalse();
                    assertThat(member.path("unknownTotal").asInt()).isEqualTo(1);
                    assertThat(member.path("unknownTruncated").asBoolean()).isFalse();
                    assertThat(member.path("busyTotal").asInt()).isZero();
                    assertThat(member.has("nextFreeStart")).isTrue();
                    assertThat(member.path("nextFreeStart").isNull()).isTrue();
                }
                assertThat(found).as("The same-farm worker must remain visible without exposing their name").isTrue();
                assertThat(data.path("items").size()).isLessThanOrEqualTo(10);
            }
            default -> throw new IllegalArgumentException("Unsupported reporting projection");
        }
    }

    private void assertReportingPrivacy(JsonNode result) {
        assertReportingFields(result.path("data"));
        assertThat(result.toString()).doesNotContain("PRIVATE_", "9000000", actor.user().toString(), worker.actor().user().toString());
        assertThat(result.path("sources").isArray()).isTrue();
        assertThat(result.path("sources").size()).isLessThanOrEqualTo(10);
        assertThat(json.writeValueAsBytes(result.path("data")).length).isLessThanOrEqualTo(65536);
    }

    private void assertReportingFields(JsonNode node) {
        if (node.isObject()) {
            assertThat(node.propertyNames()).doesNotContain("purchasePrice", "source", "createdBy", "actorId", "note", "reason",
                    "farmId", "createdAt", "updatedAt", "unitPrice", "referencePrice", "costAmount", "fullName", "displayName",
                    "farmDisplayName", "email", "password", "evidence", "boundaries");
            for (String field : node.propertyNames()) assertReportingFields(node.path(field));
        } else if (node.isArray()) {
            for (JsonNode item : node) assertReportingFields(item);
        }
    }

    private UUID operationalRecord(String name) throws Exception {
        LocalDateTime at = LocalDateTime.now().minusMinutes(1).withNano(0);
        String route;
        Map<String, Object> body;
        switch (name) {
            case "care.record" -> {
                route = "/care-records";
                body = Map.of("cattleId", target, "performedAt", at, "content", "Recorded observation", "result", "Recorded condition", "note", "PRIVATE_NOTE");
            }
            case "vaccination.record" -> {
                route = "/vaccination-records";
                body = Map.of("cattleId", target, "vaccineName", "Recorded vaccine", "dosage", "Recorded dose", "vaccinatedAt", at,
                        "reaction", "PRIVATE_REACTION", "note", "PRIVATE_NOTE");
            }
            case "feeding.log" -> {
                UUID barn = UUID.randomUUID(), feed = UUID.randomUUID();
                jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')", barn, actor.farm(), "SDK record barn");
                jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status) VALUES (?,?,?,'kg',12000,'ACTIVE')", feed, actor.farm(), "SDK record feed");
                route = "/daily-feed-logs";
                body = Map.of("barnId", barn, "feedTypeId", feed, "actualQuantity", 10, "fedAt", at, "note", "PRIVATE_NOTE");
            }
            default -> throw new IllegalArgumentException("Unsupported record fixture");
        }
        return UUID.fromString(call(as(post(route), actor).header("Idempotency-Key", UUID.randomUUID()), body, 201).at("/data/id").asString());
    }

    private static CallToolRequest toolRequest(String name, Map<String, Object> arguments) {
        return CallToolRequest.builder(name).arguments(arguments).build();
    }}
