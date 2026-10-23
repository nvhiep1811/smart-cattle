package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import java.io.ByteArrayInputStream;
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
import java.security.KeyStore;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real loopback HTTPS/cookies; MCP OFF and no OAuth signing keys, clients or grants are configured. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "server.address=127.0.0.1", "app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true",
        "app.mcp.enabled=false", "app.approvals.human.enabled=true", "server.forward-headers-strategy=none"})
class HumanApprovalIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String STORE_PASSWORD = "owned-human-fixture-only";
    private static Path directory;
    private static int port;
    private static SSLContext trust;
    @Autowired ApplicationContext application;

    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { port = socket.getLocalPort(); }
        directory = Files.createTempDirectory("smartcattle-human-https-fixture-");
        Path store = directory.resolve("tls.p12");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool");
        var generation = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-storetype", "PKCS12",
                "-keystore", store.toString(), "-storepass", STORE_PASSWORD, "-keypass", STORE_PASSWORD, "-noprompt")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (!generation.waitFor(20, TimeUnit.SECONDS)) { generation.destroyForcibly(); throw new IllegalStateException("Fixture key generation timed out"); }
        if (generation.exitValue() != 0) throw new IllegalStateException("Fixture key generation failed");
        var keystore = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(store)) { keystore.load(input, STORE_PASSWORD.toCharArray()); }
        var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); factory.init(keystore);
        trust = SSLContext.getInstance("TLS"); trust.init(null, factory.getTrustManagers(), null);
        properties.add("server.port", () -> port);
        properties.add("server.servlet.context-path", () -> "/api/v1");
        properties.add("server.ssl.enabled", () -> true);
        properties.add("server.ssl.key-store", () -> store.toUri().toString());
        properties.add("server.ssl.key-store-type", () -> "PKCS12");
        properties.add("server.ssl.key-store-password", () -> STORE_PASSWORD);
        properties.add("app.approvals.human.origin", HumanApprovalIntegrationTest::origin);
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc);
        if (directory != null) {
            Files.deleteIfExists(directory.resolve("tls.p12"));
            Files.deleteIfExists(directory);
        }
    }
    private static String origin() { return "https://127.0.0.1:" + port; }
    private String base() { return origin() + "/api/v1"; }
    private record Browser(HttpClient client, CookieManager cookies) { }
    private Browser browser() {
        var cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        return new Browser(HttpClient.newBuilder().sslContext(trust).cookieHandler(cookies).followRedirects(HttpClient.Redirect.NEVER).build(), cookies);
    }
    private HttpResponse<String> get(Browser browser, String path) throws Exception {
        return browser.client().send(HttpRequest.newBuilder(URI.create(base() + path)).timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> post(Browser browser, String path, Map<String, String> fields) throws Exception {
        String content = fields.entrySet().stream().map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue())).collect(Collectors.joining("&"));
        return send(browser, path, content, origin(), false);
    }
    private HttpResponse<String> send(Browser browser, String path, String content, String origin, boolean chunked) throws Exception {
        var publisher = chunked ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)))
                : HttpRequest.BodyPublishers.ofString(content);
        return browser.client().send(HttpRequest.newBuilder(URI.create(base() + path)).timeout(Duration.ofSeconds(10))
                .header("Origin", origin).header("Content-Type", "application/x-www-form-urlencoded").POST(publisher).build(), HttpResponse.BodyHandlers.ofString());
    }
    private String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private String csrf(String html) {
        var match = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(html);
        assertThat(match.find()).as("The native page renders its deferred CSRF token").isTrue(); return match.group(1);
    }
    private String session(Browser browser) {
        return browser.cookies().getCookieStore().getCookies().stream().filter(cookie -> cookie.getName().equals("SMARTCATTLE_MCP_SESSION"))
                .findFirst().orElseThrow().getValue();
    }
    private HttpResponse<String> login(Browser browser) throws Exception {
        var page = get(browser, "/approvals/login"); assertThat(page.statusCode()).isEqualTo(200);
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
        return post(browser, "/approvals/login", Map.of("_csrf", csrf(page.body()), "username", username, "password", "StrongPass!123"));
    }

    @Test void nativeLoginWithoutMcpUsesOneSecureCookieRotatesSessionAndCannotAuthenticateRest() throws Exception {
        Browser browser = browser();
        var page = get(browser, "/approvals/login"); assertThat(page.statusCode()).isEqualTo(200);
        String cookie = page.headers().allValues("Set-Cookie").stream().filter(value -> value.startsWith("SMARTCATTLE_MCP_SESSION=")).findFirst().orElseThrow();
        assertThat(cookie).contains("Secure", "HttpOnly", "SameSite=Lax", "Path=/api/v1");
        String initial = session(browser);
        long refreshBefore = jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id=?", Long.class, actor.user());
        assertThat(login(browser).statusCode()).isEqualTo(302);
        assertThat(session(browser)).isNotEqualTo(initial);
        assertThat(get(browser, "/agent/conversations").statusCode()).isEqualTo(401);
        assertThat(get(browser, "/.well-known/oauth-authorization-server").statusCode()).isEqualTo(401);
        assertThat(application.containsBean("mcpSigningKey")).isFalse();
        assertThat(application.containsBean("mcpAuthorizationChain")).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id=?", Long.class, actor.user())).isEqualTo(refreshBefore);
        verifyNoInteractions(planner, drafts, generator);
    }

    @Test void longTokenVersionWorksAndARevokedLoginIsNotKeptAliveByGet() throws Exception {
        long version = (long) Integer.MAX_VALUE + 17;
        jdbc.update("UPDATE users SET token_version=? WHERE id=?", version, actor.user());
        Browser browser = browser(); assertThat(login(browser).statusCode()).isEqualTo(302);
        assertThat(get(browser, "/approvals/login").body()).doesNotContain("name=\"username\"");
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", actor.user());
        assertThat(get(browser, "/approvals/login").body()).contains("name=\"username\"");
    }

    @Test void csrfCrossOriginChunkedOversizeAndEncodedLocatorsFailBeforeAnyDecision() throws Exception {
        Browser browser = browser();
        assertThat(post(browser, "/approvals/login", Map.of("username", "fixture", "password", "fixture")).statusCode()).isEqualTo(403);
        assertThat(send(browser, "/approvals/login", "username=fixture&password=fixture", "https://foreign.example.test", false).statusCode()).isEqualTo(403);
        assertThat(send(browser, "/approvals/login", "username=" + "x".repeat(8300), origin(), true).statusCode()).isEqualTo(413);
        assertThat(get(browser, "/approvals/login?returnUrl=https://foreign.example.test").statusCode()).isEqualTo(400);
        assertThat(get(browser, "/approvals/delegated/%31-1-1-1-1").statusCode()).isIn(400, 404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }

    @Test void forwardedProtoDoesNotTurnPlaintextIntoNativeHttpsAndJwtIsNotHumanApproval() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/approvals/login").header("X-Forwarded-Proto", "https").header("X-Forwarded-Host", "127.0.0.1:" + port))
                .andExpect(status().isBadRequest());
        Browser browser = browser();
        var response = browser.client().send(HttpRequest.newBuilder(URI.create(base() + "/approvals/delegated/" + UUID.randomUUID()))
                .header("Authorization", actor.bearer()).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("Location").orElseThrow()).endsWith("/api/v1/approvals/login");
    }

    @Test void logoutRequiresPostAndCsrfAndNeverApprovesASavedPostAfterLogin() throws Exception {
        Browser browser = browser();
        var anonymous = get(browser, "/approvals/login"); assertThat(anonymous.statusCode()).isEqualTo(200);
        String unknown = UUID.randomUUID().toString();
        assertThat(post(browser, "/approvals/delegated/" + unknown + "/approve", Map.of("_csrf", csrf(anonymous.body()))).statusCode()).isEqualTo(302);
        var authenticated = login(browser);
        assertThat(authenticated.statusCode()).isEqualTo(302);
        assertThat(authenticated.headers().firstValue("Location").orElseThrow()).doesNotContain(unknown, "/approve");
        assertThat(get(browser, "/approvals/logout").statusCode()).isEqualTo(405);
        assertThat(post(browser, "/approvals/logout", Map.of()).statusCode()).isEqualTo(403);
        var page = get(browser, "/approvals/login");
        assertThat(post(browser, "/approvals/logout", Map.of("_csrf", csrf(page.body()))).statusCode()).isEqualTo(302);
        assertThat(get(browser, "/approvals/delegated/" + UUID.randomUUID()).statusCode()).isEqualTo(302);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
}
