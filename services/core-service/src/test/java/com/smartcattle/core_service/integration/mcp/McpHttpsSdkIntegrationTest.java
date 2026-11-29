package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.mcp.NativeBrowserFixture;
import org.junit.jupiter.api.AutoClose;

import com.smartcattle.core_service.integration.mcp.McpTokenCodec;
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
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

/** Real loopback HTTPS, native OAuth, real cookies and official SDK. No external provider or production data. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT,
        properties = {"server.address=127.0.0.1", "app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true"})
class McpHttpsSdkIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    @AutoClose private final NativeBrowserFixture browserFixture = new NativeBrowserFixture();
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final UUID FARM = UUID.randomUUID();
    private static final UUID BROWSER_FARM = UUID.randomUUID();
    private static final String CLIENT = "https-sdk-fixture";
    private static final String HTTPS_CALLBACK = "https://client.example.test/callback";
    private static final String LOOPBACK_CALLBACK = "http://127.0.0.1:6276/oauth/callback";
    private static final String VERIFIER = "sdk-fixture-verifier-0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "fixture-keystore-only";
    private static Path directory;
    private static int port;
    private static int restPort;
    private static SSLContext trust;
    private static String certificateSpki;
    @Autowired McpTokenCodec tokens;

    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { port = socket.getLocalPort(); }
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { restPort = socket.getLocalPort(); }
        directory = Files.createTempDirectory("smartcattle-mcp-https-fixture-");
        Path store = directory.resolve("tls.p12"), key = directory.resolve("oauth.pem");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool");
        var generation = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-storetype", "PKCS12",
                "-keystore", store.toString(), "-storepass", PASSWORD, "-keypass", PASSWORD, "-noprompt")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (!generation.waitFor(20, TimeUnit.SECONDS)) { generation.destroyForcibly(); throw new IllegalStateException("Fixture key generation timed out"); }
        if (generation.exitValue() != 0) throw new IllegalStateException("Fixture key generation failed");
        var keystore = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(store)) { keystore.load(input, PASSWORD.toCharArray()); }
        certificateSpki = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(keystore.getCertificate("fixture").getPublicKey().getEncoded()));
        var trustFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); trustFactory.init(keystore);
        trust = SSLContext.getInstance("TLS"); trust.init(null, trustFactory.getTrustManagers(), null);
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        Files.writeString(key, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n");
        properties.add("server.port", () -> restPort); properties.add("server.servlet.context-path", () -> "/api/v1");
        properties.add("server.ssl.enabled", () -> false);
        properties.add("app.mcp.tls.enabled", () -> true); properties.add("app.mcp.tls.port", () -> port);
        properties.add("app.mcp.tls.key-store-file", store::toString); properties.add("app.mcp.tls.key-store-password", () -> PASSWORD);
        properties.add("app.mcp.enabled", () -> true);
        properties.add("app.mcp.access.allowed-farms", () -> FARM + "," + BROWSER_FARM);
        properties.add("app.mcp.oauth.issuer", McpHttpsSdkIntegrationTest::issuer);
        properties.add("app.mcp.oauth.resource", () -> issuer() + "/mcp");
        properties.add("app.mcp.oauth.signing-key-file", key::toString); properties.add("app.mcp.oauth.key-id", () -> "https-fixture-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> CLIENT); properties.add("app.mcp.oauth.clients[0].name", () -> "SDK fixture");
        properties.add("app.mcp.oauth.clients[0].redirect-uris[0]", () -> HTTPS_CALLBACK);
        properties.add("app.mcp.oauth.clients[0].redirect-uris[1]", () -> LOOPBACK_CALLBACK);
        properties.add("app.mcp.oauth.clients[0].scopes[0]", () -> "mcp.read");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc);
        if (directory != null) {
            for (String file : new String[]{"tls.p12", "oauth.pem"}) Files.deleteIfExists(directory.resolve(file));
            Files.deleteIfExists(directory);
        }
    }
    private static String issuer() { return "https://127.0.0.1:" + port + "/api/v1"; }
    private String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> form(HttpClient client, String path, Map<String, String> fields) throws Exception {
        String body = fields.entrySet().stream().map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue())).collect(Collectors.joining("&"));
        return client.send(HttpRequest.newBuilder(URI.create(issuer() + path)).timeout(Duration.ofSeconds(10))
                .header("Origin", "https://127.0.0.1:" + port).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    private String csrf(String html) {
        var match = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(html);
        assertThat(match.find()).as("native CSRF field is rendered").isTrue(); return match.group(1);
    }
    private String query(String location, String name) {
        String value = UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst(name);
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
    @Test void defaultOffDoesNotAdvertiseRefreshAndReturnsAProtocolErrorInsteadOfBrowserLogin() throws Exception {
        var http = browserFixture.browser(trust, null);
        var discovery = get(http, issuer() + "/.well-known/oauth-authorization-server");
        assertThat(discovery.statusCode()).isEqualTo(200);
        assertThat(discovery.body()).doesNotContain("offline_access", "refresh_token");
        var resource = get(http, issuer() + "/.well-known/oauth-protected-resource");
        assertThat(resource.statusCode()).isEqualTo(200);
        assertThat(resource.body()).doesNotContain("offline_access");
        var rejected = form(http, "/oauth2/token",
                Map.of("grant_type", "refresh_token", "client_id", CLIENT, "refresh_token", "A".repeat(43)));
        assertThat(rejected.statusCode()).isEqualTo(400);
        assertThat(rejected.headers().firstValue("location")).isEmpty();
        assertThat(json.readTree(rejected.body()).path("error").asString()).isEqualTo("unsupported_grant_type");
    }
    @Test
    @EnabledIfEnvironmentVariable(named = "SMARTCATTLE_MCP_BROWSER_SMOKE", matches = "1")
    void chromeSubmitsSameOriginFormsAndReachesBothRegisteredCallbacks() throws Exception {
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", BROWSER_FARM, "Browser demo farm");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), BROWSER_FARM, actor.user());
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
        Path script = Path.of("..", "..", "tools", "mcp", "oauth_browser_smoke.py").toAbsolutePath().normalize();
        var child = new ProcessBuilder("python", script.toString()).redirectErrorStream(true).start();
        try {
            try (var fixture = child.getOutputStream()) {
                fixture.write(json.writeValueAsBytes(Map.of(
                        "issuer", issuer(), "clientId", CLIENT, "username", username, "password", "StrongPass!123",
                        "farmId", BROWSER_FARM.toString(), "httpsCallback", HTTPS_CALLBACK, "loopbackCallback", LOOPBACK_CALLBACK,
                        "certificateSpki", certificateSpki, "proofFile", Path.of("target", "mcp-browser-consent.png").toString())));
            }
            assertThat(child.waitFor(75, TimeUnit.SECONDS)).as("Chrome OAuth smoke completed").isTrue();
            String evidence = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(child.exitValue()).as("Chrome OAuth smoke: %s", evidence.strip()).isZero();
            assertThat(evidence).contains("HTTPS: login and consent reached the registered callback",
                    "Loopback: login and consent reached the registered callback");
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }
    @Test void realHttpsLoginConsentCookieAndSdkReadAreBoundToCurrentFarm() throws Exception {
        var ordinaryHttp = browserFixture.browser(null, null);
        assertThat(get(ordinaryHttp, "http://127.0.0.1:" + restPort + "/api/v1/actuator/health/liveness").statusCode()).isEqualTo(200);
        assertThat(get(ordinaryHttp, "http://127.0.0.1:" + restPort + "/api/v1/mcp/login").statusCode()).isEqualTo(400);
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", FARM, "HTTPS granted farm");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')", UUID.randomUUID(), FARM, actor.user());
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", UUID.randomUUID(), FARM, "HTTPS permitted barn");
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", UUID.randomUUID(), actor.farm(), "PRIVATE forbidden barn");
        var cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        var browser = browserFixture.browser(trust, cookies);
        var page = get(browser, issuer() + "/mcp/login"); assertThat(page.statusCode()).isEqualTo(200);
        String cookie = page.headers().allValues("Set-Cookie").stream().filter(value -> value.startsWith("SMARTCATTLE_MCP_SESSION=")).findFirst().orElseThrow();
        assertThat(cookie).contains("Secure", "HttpOnly", "SameSite=Lax", "Path=/api/v1");
        String before = cookies.getCookieStore().getCookies().stream().filter(value -> value.getName().equals("SMARTCATTLE_MCP_SESSION")).findFirst().orElseThrow().getValue();
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
        assertThat(form(browser, "/mcp/login", Map.of("_csrf", csrf(page.body()), "username", username, "password", "StrongPass!123")).statusCode()).isEqualTo(302);
        String after = cookies.getCookieStore().getCookies().stream().filter(value -> value.getName().equals("SMARTCATTLE_MCP_SESSION")).findFirst().orElseThrow().getValue();
        assertThat(after).isNotEqualTo(before);
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
        String authorization = issuer() + "/oauth2/authorize?response_type=code&client_id=" + CLIENT + "&redirect_uri=" + encode("https://client.example.test/callback")
                + "&scope=mcp.read&state=fixture-only&resource=" + encode(issuer() + "/mcp") + "&code_challenge=" + challenge + "&code_challenge_method=S256";
        var redirect = get(browser, authorization); assertThat(redirect.statusCode()).isEqualTo(302);
        URI consentUri = URI.create(issuer()).resolve(redirect.headers().firstValue("Location").orElseThrow());
        assertThat(consentUri.getHost()).isEqualTo("127.0.0.1"); assertThat(consentUri.getPort()).isEqualTo(port);
        var consent = get(browser, consentUri.toString()); assertThat(consent.statusCode()).isEqualTo(200);
        var approved = form(browser, "/mcp/consent", Map.of("_csrf", csrf(consent.body()), "client_id", CLIENT,
                "state", query(consentUri.toString(), "state"), "farmId", FARM.toString(), "decision", "approve"));
        assertThat(approved.statusCode()).isEqualTo(303);
        String code = query(approved.headers().firstValue("Location").orElseThrow(), "code");
        var exchanged = form(browser, "/oauth2/token", Map.of("grant_type", "authorization_code", "client_id", CLIENT,
                "code", code, "redirect_uri", "https://client.example.test/callback", "code_verifier", VERIFIER, "resource", issuer() + "/mcp"));
        assertThat(exchanged.statusCode()).isEqualTo(200);
        String token = json.readTree(exchanged.body()).path("access_token").asString();
        var transport = HttpClientStreamableHttpTransport.builder("https://127.0.0.1:" + port).endpoint("/api/v1/mcp")
                .jsonMapper(new JacksonMcpJsonMapper(json)).openConnectionOnStartup(false).resumableStreams(false)
                .clientBuilder(browserFixture.transportBuilder(trust))
                .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + token)).connectTimeout(Duration.ofSeconds(5)).build();
        try (var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build()) {
            assertThat(client.initialize().protocolVersion()).isEqualTo("2025-11-25");
            assertThat(client.listTools().tools()).extracting(Tool::name).contains("barn_list").doesNotContain("herd_report", "proposal_execute");
            var result = client.callTool(toolRequest("barn_list", Map.of())); assertThat(result.isError()).isFalse();
            assertThat(json.writeValueAsString(result.structuredContent())).contains("HTTPS permitted barn").doesNotContain("PRIVATE forbidden barn");
            jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", tokens.decode(token).grantId());
            assertThatThrownBy(client::listTools).isInstanceOf(RuntimeException.class);
        }
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }

    private static CallToolRequest toolRequest(String name, Map<String, Object> arguments) {
        return CallToolRequest.builder(name).arguments(arguments).build();
    }}
