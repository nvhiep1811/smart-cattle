package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.CoreServiceApplication;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import com.smartcattle.core_service.testsupport.mcp.NativeBrowserFixture;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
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
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Starts and closes two real servlet containers against one disposable PostgreSQL schema. */
@EnabledIfEnvironmentVariable(named = "SMARTCATTLE_MCP_RESTART_FIXTURE", matches = "1")
class McpSigningRestartRehearsalTest {
    private static final String CLIENT = "restart-fixture";
    private static final String CALLBACK = "https://client.example.test/callback";
    private static final String VERIFIER = "restart-fixture-verifier-0123456789abcdef0123456789abcdef";
    private static final String PASSWORD = "StrongPass!123";
    private static final String TLS_PASSWORD = "disposable-fixture-only";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private final JsonMapper json = JsonMapper.builder().build();

    @Test @Timeout(300)
    void preRestartRefreshCredentialRenewsOverHttpsAfterCoreReloadsTheSigningKey(@TempDir Path temp) throws Exception {
        DedicatedTestDatabase.requireConfiguredTarget();
        assertThat(System.getenv("SPRING_DATA_REDIS_HOST")).isIn("127.0.0.1", "localhost");
        assertThat(System.getenv("SPRING_DATA_REDIS_DATABASE")).isEqualTo("15");
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        String origin = "https://127.0.0.1:" + port, issuer = origin + "/api/v1";
        var schema = new AgentQuotaTestSchema();
        var farm = UUID.randomUUID();
        var store = temp.resolve("fixture-tls.p12");
        SSLContext trust = fixtureTls(store);
        var signing = temp.resolve("fixture-signing.pem");
        writeSigningKey(signing);
        JsonNode before;
        UUID initialGrant;
        try (var first = boot(schema, store, signing, port, farm, "fixture-before");
                var clients = new NativeBrowserFixture()) {
            var rest = clients.browser(null, null);
            var browser = clients.browser(trust, new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER));
            String restOrigin = "http://127.0.0.1:" + ((ServletWebServerApplicationContext) first).getWebServer().getPort();
            String username = "rotation_" + UUID.randomUUID().toString().replace("-", "");
            var signup = rest.send(HttpRequest.newBuilder(URI.create(restOrigin + "/api/v1/test/farms")).timeout(TIMEOUT)
                            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of(
                                    "username", username, "email", username + "@example.test", "password", PASSWORD, "farmName", "Account fixture"))))
                            .build(), HttpResponse.BodyHandlers.ofString());
            assertThat(signup.statusCode()).as("Create the disposable owner").isEqualTo(201);
            String user = json.readTree(signup.body()).at("/data/user/id").asString();
            var jdbc = first.getBean(JdbcTemplate.class);
            jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", farm, "Rotation fixture farm");
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                    UUID.randomUUID(), farm, UUID.fromString(user));
            jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')",
                    UUID.randomUUID(), farm, "Rotation fixture barn");
            assertOnlyPublicKey(browser, issuer, "fixture-before");
            before = consent(browser, issuer, origin, username, farm);
            initialGrant = first.getBean(McpTokenCodec.class).decode(before.path("access_token").asString()).grantId();
            assertReadable(clients, trust, origin, before.path("access_token").asString());
        }

        // No Core context or browser session is carried over; only the database and the test TLS identity survive.
        writeSigningKey(signing);
        try (var second = boot(schema, store, signing, port, farm, "fixture-after");
                var clients = new NativeBrowserFixture()) {
            try {
                var http = clients.browser(trust, null);
                assertOnlyPublicKey(http, issuer, "fixture-after");
                assertThat(mcpListStatus(http, issuer, before.path("access_token").asString()))
                        .as("Old signing key is not trusted by the restarted MCP endpoint").isEqualTo(401);
                var refresh = form(http, issuer + "/oauth2/token", origin, Map.of("grant_type", "refresh_token",
                        "client_id", CLIENT, "resource", issuer + "/mcp", "refresh_token", before.path("refresh_token").asString()));
                assertThat(refresh.statusCode()).as("Refresh uses the original credential, not a browser session").isEqualTo(200);
                var after = json.readTree(refresh.body());
                assertThat(after.path("refresh_token").asString().isBlank()).isFalse();
                assertThat(after.path("refresh_token").asString().equals(before.path("refresh_token").asString())).isFalse();
                var binding = second.getBean(McpTokenCodec.class).decode(after.path("access_token").asString());
                assertThat(binding.grantId()).isEqualTo(initialGrant);
                assertThat(binding.scopes()).containsExactly("mcp.read");
                assertReadable(clients, trust, origin, after.path("access_token").asString());
            } finally {
                schema.drop(second.getBean(JdbcTemplate.class));
            }
        }
    }

    private ConfigurableApplicationContext boot(AgentQuotaTestSchema schema, Path store, Path signing, int port, UUID farm, String kid) {
        List<String> args = new ArrayList<>(List.of("--server.address=127.0.0.1", "--server.port=0",
                "--server.servlet.context-path=/api/v1", "--server.ssl.enabled=false", "--app.mcp.enabled=true",
                "--app.mcp.tls.enabled=true", "--app.mcp.tls.port=" + port, "--app.mcp.tls.key-store-file=" + store,
                "--app.mcp.tls.key-store-password=" + TLS_PASSWORD, "--app.mcp.access.allowed-farms=" + farm,
                "--app.mcp.oauth.issuer=https://127.0.0.1:" + port + "/api/v1",
                "--app.mcp.oauth.resource=https://127.0.0.1:" + port + "/api/v1/mcp",
                "--app.mcp.oauth.signing-key-file=" + signing, "--app.mcp.oauth.key-id=" + kid,
                "--app.mcp.oauth.advertise-offline-access-in-resource-metadata=true",
                "--app.mcp.oauth.clients[0].id=" + CLIENT, "--app.mcp.oauth.clients[0].name=Restart fixture",
                "--app.mcp.oauth.clients[0].redirect-uris[0]=" + CALLBACK, "--app.mcp.oauth.clients[0].scopes[0]=mcp.read",
                "--app.mcp.oauth.clients[0].refresh-enabled=true", "--spring.jmx.enabled=false"));
        schema.bind((name, value) -> args.add("--" + name + "=" + value.get()));
        return new SpringApplicationBuilder(CoreServiceApplication.class, AiMeteredAgentHttpTestDatabase.Readiness.class)
                .registerShutdownHook(false).run(args.toArray(String[]::new));
    }

    private JsonNode consent(HttpClient browser, String issuer, String origin, String username, UUID farm) throws Exception {
        var login = get(browser, issuer + "/mcp/login");
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(form(browser, issuer + "/mcp/login", origin, Map.of("_csrf", csrf(login.body()),
                "username", username, "password", PASSWORD)).statusCode()).isEqualTo(302);
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
        var authorization = get(browser, issuer + "/oauth2/authorize?response_type=code&client_id=" + CLIENT
                + "&redirect_uri=" + encode(CALLBACK) + "&scope=" + encode("mcp.read offline_access")
                + "&state=restart-fixture-state&resource=" + encode(issuer + "/mcp") + "&code_challenge=" + challenge + "&code_challenge_method=S256");
        assertThat(authorization.statusCode()).isEqualTo(302);
        URI consent = URI.create(issuer).resolve(authorization.headers().firstValue("Location").orElseThrow());
        assertThat(consent.getHost()).isEqualTo("127.0.0.1");
        assertThat(consent.getPort()).isEqualTo(URI.create(issuer).getPort());
        assertThat(consent.getPath()).isEqualTo("/api/v1/mcp/consent");
        var page = get(browser, consent.toString());
        assertThat(page.statusCode()).isEqualTo(200);
        var approved = form(browser, issuer + "/mcp/consent", origin, Map.of("_csrf", csrf(page.body()),
                "client_id", CLIENT, "state", query(consent.toString(), "state"), "farmId", farm.toString(), "decision", "approve"));
        assertThat(approved.statusCode()).isEqualTo(303);
        String code = query(approved.headers().firstValue("Location").orElseThrow(), "code");
        var token = form(browser, issuer + "/oauth2/token", origin, Map.of("grant_type", "authorization_code",
                "client_id", CLIENT, "code", code, "redirect_uri", CALLBACK, "code_verifier", VERIFIER, "resource", issuer + "/mcp"));
        assertThat(token.statusCode()).isEqualTo(200);
        var response = json.readTree(token.body());
        assertThat(response.path("refresh_token").asString().isBlank()).isFalse();
        return response;
    }

    private void assertOnlyPublicKey(HttpClient http, String issuer, String kid) throws Exception {
        var response = get(http, issuer + "/oauth2/jwks");
        assertThat(response.statusCode()).isEqualTo(200);
        var keys = json.readTree(response.body()).path("keys");
        assertThat(keys.isArray()).isTrue();
        assertThat(keys.size()).isOne();
        assertThat(keys.get(0).path("kid").asString()).isEqualTo(kid);
        assertThat(keys.get(0).path("kty").asString()).isEqualTo("RSA");
        for (var privateField : List.of("d", "p", "q", "dp", "dq", "qi", "oth"))
            assertThat(keys.get(0).has(privateField)).isFalse();
    }

    private int mcpListStatus(HttpClient http, String issuer, String token) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(issuer + "/mcp")).timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private void assertReadable(NativeBrowserFixture fixture, SSLContext trust, String origin, String token) {
        var transport = HttpClientStreamableHttpTransport.builder(origin).endpoint("/api/v1/mcp")
                .jsonMapper(new JacksonMcpJsonMapper(json)).openConnectionOnStartup(false).resumableStreams(false)
                .clientBuilder(fixture.transportBuilder(trust))
                .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + token)).connectTimeout(TIMEOUT).build();
        try (var client = McpClient.sync(transport).requestTimeout(TIMEOUT).build()) {
            client.initialize();
            var read = client.callTool(CallToolRequest.builder("barn_list").arguments(Map.of()).build());
            assertThat(read.isError()).isFalse();
            assertThat(json.writeValueAsString(read.structuredContent())).contains("Rotation fixture barn");
        }
    }

    private HttpResponse<String> get(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> form(HttpClient http, String url, String origin, Map<String, String> fields) throws Exception {
        String body = fields.entrySet().stream().map(e -> encode(e.getKey()) + "=" + encode(e.getValue())).collect(Collectors.joining("&"));
        return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).header("Origin", origin)
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String csrf(String html) {
        var field = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(html);
        assertThat(field.find()).as("Native CSRF input exists").isTrue();
        return field.group(1);
    }

    private String query(String url, String name) {
        return URLDecoder.decode(UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst(name), StandardCharsets.UTF_8);
    }

    private String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    private void writeSigningKey(Path path) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        Files.writeString(path, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder().encodeToString(
                generator.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
    }

    private SSLContext fixtureTls(Path store) throws Exception {
        var keytool = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool");
        var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "2", "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1", "-storetype", "PKCS12",
                "-keystore", store.toString(), "-storepass", TLS_PASSWORD, "-keypass", TLS_PASSWORD, "-noprompt")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("Test certificate creation exceeded its deadline");
        }
        assertThat(process.exitValue()).isZero();
        var keystore = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(store)) { keystore.load(input, TLS_PASSWORD.toCharArray()); }
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keystore);
        var ssl = SSLContext.getInstance("TLS");
        ssl.init(null, trust.getTrustManagers(), null);
        return ssl;
    }
}
