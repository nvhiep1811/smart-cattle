package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;

import com.smartcattle.core_service.domain.agent.planning.GatewayIntentPlanner;
import com.smartcattle.core_service.config.properties.R2Properties;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.integration.ai.HttpVisionClient;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Explicit live-provider acceptance; never enabled by the ordinary regression suite. */
@EnabledIfSystemProperty(named = "ai.provider.e2e.enabled", matches = "true")
@SpringBootTest(properties = {
        "app.subscription.entitlements.mode=ENFORCE",
        "app.email.outbox.delivery-enabled=false",
        "app.payos.enabled=false",
        "app.diagnosis.cleanup.scan-delay=PT24H"
})
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AiProviderEndToEndIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final Set<String> OWNED_IPS = ConcurrentHashMap.newKeySet();
    private static boolean cleanupLedgerCreated;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @Autowired PlatformTransactionManager transactions;
    @MockitoSpyBean GatewayIntentPlanner planner;
    @MockitoSpyBean HttpVisionClient vision;
    @MockitoSpyBean DiagnosisImageStorage storage;

    private record Actor(UUID user, UUID farm, String bearer) {}

    @DynamicPropertySource
    static void isolatedLiveConfiguration(DynamicPropertyRegistry registry) {
        for (String variable : List.of("SPRING_DATA_REDIS_URL", "SPRING_APPLICATION_JSON")) {
            String value = System.getenv(variable);
            assertThat(value == null || value.isBlank())
                    .as("Inherited routing overrides are not allowed: " + variable).isTrue();
        }
        for (String property : List.of("spring.data.redis.url", "spring.application.json")) {
            String value = System.getProperty(property);
            assertThat(value == null || value.isBlank())
                    .as("Inherited routing overrides are not allowed: " + property).isTrue();
        }
        requireValue("SPRING_DATASOURCE_USERNAME");
        requireValue("SPRING_DATASOURCE_PASSWORD");
        Map<String, Supplier<Object>> schemaProperties = new HashMap<>();
        SCHEMA.bind(schemaProperties::put);
        schemaProperties.forEach(registry::add);
        String schema = (String) schemaProperties.get("spring.flyway.default-schema").get();
        bindDedicatedConnections(registry, System.getenv("SPRING_DATASOURCE_USERNAME"),
                System.getenv("SPRING_DATASOURCE_PASSWORD"), System.getenv("SPRING_DATA_REDIS_PASSWORD"), schema,
                DedicatedTestDatabase.requireConfiguredTarget());
        assertThat("localhost".equals(System.getenv("SPRING_DATA_REDIS_HOST"))
                && "16379".equals(System.getenv("SPRING_DATA_REDIS_PORT")))
                .as("Only the existing dedicated Redis test port is allowed").isTrue();
        requireValue("GEMINI_API_KEY");
        assertThat(System.getenv("GEMINI_MODEL")).matches("[A-Za-z0-9._-]{1,80}");
        for (String variable : List.of("APP_AI_SERVICE_TOKEN", "R2_ENDPOINT_URL", "R2_ACCESS_KEY_ID",
                "R2_SECRET_ACCESS_KEY", "R2_BUCKET_NAME")) requireValue(variable);
        assertThat("http://127.0.0.1:8000".equals(System.getenv("APP_AI_BASE_URL")))
                .as("Live Vision must use the existing loopback AI service").isTrue();
        registry.add("app.ai.enabled", () -> true);
        registry.add("app.ai.base-url", () -> "http://127.0.0.1:8000");
        registry.add("app.ai.request-timeout", () -> "PT30S");
        if (System.getProperty("vision.live.fixture") != null) {
            registry.add("app.ai.require-input-gate", () -> true);
        }
        registry.add("spring.data.redis.database", () -> 15);
    }

    static void bindDedicatedConnections(DynamicPropertyRegistry registry, String user, String password,
                                         String redisPassword, String schema) {
        // Explicit default used by the provider-free binding contract test, not by the live fixture.
        bindDedicatedConnections(registry, user, password, redisPassword, schema,
                "jdbc:postgresql://localhost:55432/smartcattle_test");
    }

    static void bindDedicatedConnections(DynamicPropertyRegistry registry, String user, String password,
                                         String redisPassword, String schema, String baseUrl) {
        assertThat(schema).matches("agent_quota_it_[a-f0-9]{32}");
        var target = DedicatedTestDatabase.requireTarget(baseUrl);
        assertThat(target.getRawQuery()).as("Binding owns the fixture schema").isNull();
        // Dynamic properties win over inherited Hikari/Flyway URLs before either opens a connection.
        for (String property : List.of("spring.datasource.url", "spring.datasource.hikari.jdbc-url", "spring.flyway.url")) {
            registry.add(property, () -> baseUrl + "?currentSchema=" + schema);
        }
        for (String property : List.of("spring.datasource.username", "spring.datasource.hikari.username", "spring.flyway.user")) {
            registry.add(property, () -> user);
        }
        for (String property : List.of("spring.datasource.password", "spring.datasource.hikari.password", "spring.flyway.password")) {
            registry.add(property, () -> password);
        }
        registry.add("spring.data.redis.host", () -> "localhost");
        registry.add("spring.data.redis.port", () -> 16379);
        registry.add("spring.data.redis.database", () -> 15);
        registry.add("spring.data.redis.password", () -> redisPassword == null ? "" : redisPassword);
        registry.add("spring.data.redis.client-type", () -> "lettuce");
    }

    static void assertDedicatedRedis(StringRedisTemplate redis) {
        assertThat(redis.getConnectionFactory()).isInstanceOf(LettuceConnectionFactory.class);
        LettuceConnectionFactory factory = (LettuceConnectionFactory) redis.getConnectionFactory();
        assertThat(factory.getClusterConfiguration() == null && factory.getSentinelConfiguration() == null
                && "localhost".equals(factory.getHostName()) && factory.getPort() == 16379
                && factory.getDatabase() == 15)
                .as("Effective Redis must be standalone localhost:16379 database 15 before fixture writes or cleanup")
                .isTrue();
    }

    @BeforeAll
    static void durableFixtureCleanupLedger(@Autowired JdbcTemplate jdbc, @Autowired StringRedisTemplate redis) {
        assertDedicatedRedis(redis);
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).matches("agent_quota_it_[a-f0-9]{32}");
        jdbc.execute("""
                CREATE TABLE provider_e2e_objects (
                    object_key TEXT PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id),
                    kind TEXT NOT NULL CHECK (kind IN ('TEMPORARY','PERMANENT')),
                    status TEXT NOT NULL DEFAULT 'PENDING_CLEANUP', attempt_count INT NOT NULL DEFAULT 0,
                    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(), last_error_category TEXT
                )
                """);
        cleanupLedgerCreated = true;
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc, @Autowired StringRedisTemplate redis,
                        @Autowired DiagnosisImageStorage storage, @Autowired R2Properties properties) {
        assertDedicatedRedis(redis);
        // Never FLUSH a shared Redis database: only keys containing our exact synthetic IP/actor identities.
        Set<String> patterns = ConcurrentHashMap.newKeySet();
        OWNED_IPS.forEach(ip -> patterns.add("*:" + ip + ":*"));
        jdbc.queryForList("SELECT id FROM users WHERE username LIKE 'provider_e2e_%'", UUID.class)
                .forEach(id -> patterns.add("*:actor:" + id + ":*"));
        for (String pattern : patterns) {
            try (var cursor = redis.scan(ScanOptions.scanOptions().match(pattern).count(100).build())) {
                while (cursor.hasNext()) {
                    String key = cursor.next();
                    redis.delete(key);
                    assertThat(redis.hasKey(key)).isFalse();
                }
            }
        }
        boolean failed = false;
        if (cleanupLedgerCreated) {
            var objects = jdbc.queryForList("SELECT object_key,farm_id,kind FROM provider_e2e_objects");
            if (!objects.isEmpty()) {
                try (S3Client client = verificationClient(properties)) {
                    for (var object : objects) {
                        String key = (String) object.get("object_key");
                        UUID farm = (UUID) object.get("farm_id");
                        boolean temporary = "TEMPORARY".equals(object.get("kind"));
                        assertOwnedKey(jdbc, farm, key, temporary);
                        try {
                            if (temporary) storage.deleteTemporary(key); else storage.deletePermanent(key);
                            assertAbsent(client, properties.bucket(), key);
                            jdbc.update("UPDATE provider_e2e_objects SET status='REMOVED' WHERE object_key=?", key);
                        } catch (RuntimeException error) {
                            failed = true;
                            jdbc.update("UPDATE provider_e2e_objects SET status='RETRY_PENDING',attempt_count=attempt_count+1,"
                                    + "next_attempt_at=now()+INTERVAL '30 seconds',last_error_category=? WHERE object_key=?",
                                    error.getClass().getSimpleName(), key);
                        }
                    }
                }
            }
        }
        assertThat(failed).as("R2 cleanup failed: retain this test schema and provider_e2e_objects retry ledger: "
                + jdbc.queryForObject("SELECT current_schema()", String.class)).isFalse();
        SCHEMA.drop(jdbc);
        System.out.println("Provider E2E cleanup: fixture R2 objects absent; owned Redis keys removed; test schema dropped.");
    }

    @Test
    void liveGeminiReplayDoesNotRedispatchOrChargeAnotherMonthlyUnit() throws Exception {
        Actor owner = owner();
        UUID cattle = cattle(owner);
        UUID conversation = UUID.fromString(call(as(post("/agent/conversations"), owner), null, 201)
                .at("/data/id").asString());
        String key = key();
        String prompt = "Tìm cá thể bò có mã PROVIDER-E2E-01.";
        var first = call(as(post("/agent/conversations/{id}/messages", conversation), owner)
                .header("Idempotency-Key", key), Map.of("content", prompt), 201).path("data");
        assertThat(first.path("kind").asString()).isEqualTo("READ");
        assertThat(first.path("toolName").asString()).isEqualTo("cattle.list");
        assertThat(first.at("/data/items/0/id").asString()).isEqualTo(cattle.toString());
        var replay = call(as(post("/agent/conversations/{id}/messages", conversation), owner)
                .header("Idempotency-Key", key), Map.of("content", prompt), 201).path("data");
        assertThat(replay).isEqualTo(first);
        assertThat(counter(owner, "AGENT", "used")).isEqualTo(1);
        assertThat(counter(owner, "AGENT", "reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Long.class, conversation)).isEqualTo(2);
        verify(planner, times(1)).plan(any(), anyString(), anyList());
        assertThat(call(as(get("/agent/conversations/{id}", conversation), owner), null, 200)
                .at("/data/messages").size()).isEqualTo(2);
    }

    @Test
    void liveOnnxAndR2ReplaySaveAndHistoryUseOneInferenceAndOneMonthlyUnit() throws Exception {
        Actor owner = owner();
        UUID cattle = cattle(owner);
        doAnswer(invocation -> {
            trackObject(owner.farm(), invocation.getArgument(0), true);
            return invocation.callRealMethod();
        }).when(storage).putTemporary(anyString(), any(), anyString());
        doAnswer(invocation -> {
            trackObject(owner.farm(), invocation.getArgument(1), false);
            return invocation.callRealMethod();
        }).when(storage).promoteTemporary(anyString(), anyString());
        String key = key();
        byte[] png = syntheticPng();
        var first = preview(owner, cattle, key, png, 201).path("data");
        UUID preview = UUID.fromString(first.path("id").asString());
        assertThat(first.at("/result/predictedLabel").asString()).isIn("LSD", "HEALTHY");
        assertThat(first.at("/result/confidence").asDouble()).isBetween(0.0, 100.0);
        assertThat(first.at("/result/modelVersion").asString()).isNotBlank();
        if (System.getProperty("vision.live.fixture") != null) {
            assertThat(first.at("/result/inputAssessment/status").asString()).isEqualTo("ACCEPTED");
        }
        assertThat(preview(owner, cattle, key, png, 201).path("data")).isEqualTo(first);
        var status = call(as(get("/farms/{farm}/ai-requests/{id}", owner.farm(), preview), owner), null, 200).path("data");
        assertThat(status.path("state").asString()).isEqualTo("SUCCEEDED");
        assertThat(status.at("/result/resourceId").asString()).isEqualTo(preview.toString());
        assertThat(status.toString()).doesNotContain("imageObjectKey", "modelVersion", "confidence");
        String temporary = jdbc.queryForObject("SELECT image_object_key FROM diagnosis_previews WHERE id=?", String.class, preview);
        R2Properties properties = new R2Properties(System.getenv("R2_ENDPOINT_URL"), System.getenv("R2_ACCESS_KEY_ID"),
                System.getenv("R2_SECRET_ACCESS_KEY"), System.getenv("R2_BUCKET_NAME"));
        try (S3Client client = verificationClient(properties)) {
            assertThat(client.headObject(HeadObjectRequest.builder().bucket(properties.bucket()).key(temporary).build())
                    .contentLength()).isEqualTo((long) png.length);
            var saved = call(as(post("/diagnoses/{id}/save", preview), owner), null, 200).path("data");
            var savedReplay = call(as(post("/diagnoses/{id}/save", preview), owner), null, 200).path("data");
            for (String field : List.of("id", "cattleId", "previewId", "result", "analyzedAt")) {
                assertThat(savedReplay.path(field)).as("Idempotent save field: " + field).isEqualTo(saved.path(field));
            }
            // PostgreSQL rounds Instant nanoseconds to microseconds; this is still the same committed resource.
            assertThat(Duration.between(Instant.parse(saved.path("createdAt").asString()),
                    Instant.parse(savedReplay.path("createdAt").asString())).abs()).isLessThan(Duration.ofNanos(1000));
            var history = call(as(get("/diagnoses").param("cattleId", cattle.toString()), owner), null, 200).path("data");
            assertThat(history.path("items").size()).isEqualTo(1);
            assertThat(history.at("/items/0/id").asString()).isEqualTo(saved.path("id").asString());
            assertThat(history.at("/items/0/previewId").asString()).isEqualTo(preview.toString());
            String permanent = jdbc.queryForObject("SELECT image_object_key FROM diagnosis_records WHERE preview_id=?",
                    String.class, preview);
            assertThat(client.headObject(HeadObjectRequest.builder().bucket(properties.bucket()).key(permanent).build())
                    .contentLength()).isEqualTo((long) png.length);
        }
        assertThat(counter(owner, "VISION", "used")).isEqualTo(1);
        assertThat(counter(owner, "VISION", "reserved")).isZero();
        verify(vision, times(1)).diagnose(any(), anyString());
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
        verify(storage, times(1)).promoteTemporary(anyString(), anyString());
    }

    private JsonNode preview(Actor actor, UUID cattle, String key, byte[] png, int expected) throws Exception {
        return call(as(multipart("/diagnoses/preview")
                .file(new MockMultipartFile("image", "synthetic.png", "image/png", png))
                .param("cattleId", cattle.toString()).header("Idempotency-Key", key), actor), null, expected);
    }

    private void trackObject(UUID farm, String key, boolean temporary) {
        assertOwnedKey(jdbc, farm, key, temporary);
        jdbc.update("INSERT INTO provider_e2e_objects(object_key,farm_id,kind) VALUES (?,?,?) ON CONFLICT DO NOTHING",
                key, farm, temporary ? "TEMPORARY" : "PERMANENT");
    }

    private static void assertOwnedKey(JdbcTemplate jdbc, UUID farm, String key, boolean temporary) {
        assertThat(jdbc.queryForObject("SELECT name FROM farms WHERE id=?", String.class, farm))
                .matches("provider_e2e_[a-f0-9]{32}");
        assertThat(key).matches(Pattern.quote("farms/" + farm + "/" + (temporary ? "diagnosis-previews/" : "diagnoses/"))
                + "[a-f0-9-]{36}/[a-f0-9]{64}\\.png");
    }

    private static S3Client verificationClient(R2Properties properties) {
        return S3Client.builder().endpointOverride(properties.endpointUri()).region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
                .forcePathStyle(true)
                .overrideConfiguration(ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofSeconds(45))
                        .apiCallAttemptTimeout(Duration.ofSeconds(15)).build())
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(3))
                        .socketTimeout(Duration.ofSeconds(10))).build();
    }

    private static void assertAbsent(S3Client client, String bucket, String key) {
        try {
            client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (S3Exception error) {
            if (error.statusCode() == 404) return;
            throw error;
        }
        throw new IllegalStateException("Fixture-owned object still exists after deletion");
    }

    private static byte[] syntheticPng() throws Exception {
        String fixture = System.getProperty("vision.live.fixture");
        if (fixture != null) {
            Path path = Path.of(fixture).toRealPath();
            Path allowed = Path.of("../../tmp").toRealPath();
            assertThat(path.startsWith(allowed)).as("Only private workspace fixture PNG is allowed").isTrue();
            assertThat(path.getFileName().toString()).matches("scope-r2-fixture-[0-9]{8}\\.png");
            assertThat(Files.size(path)).isBetween(1L, 5L * 1024 * 1024);
            BufferedImage reviewed = ImageIO.read(path.toFile());
            assertThat(reviewed).as("Fixture is a decodable image").isNotNull();
            reviewed.flush();
            return Files.readAllBytes(path);
        }
        BufferedImage image = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 256; x++) for (int y = 0; y < 256; y++) image.setRGB(x, y, 0xA0B090);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, "png", bytes)).isTrue();
        return bytes.toByteArray();
    }

    private Actor owner() throws Exception {
        String name = "provider_e2e_" + UUID.randomUUID().toString().replace("-", "");
        OWNED_IPS.add(name);
        var account = call(post("/test/farms").with(request -> {
            request.setRemoteAddr(name); return request;
        }), Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123",
                "farmName", name), 201).path("data");
        return new Actor(UUID.fromString(account.at("/user/id").asString()),
                UUID.fromString(account.at("/user/memberships/0/farmId").asString()),
                "Bearer " + account.path("token").asString());
    }

    private UUID cattle(Actor actor) {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) "
                    + "VALUES (?,?,?,'Brahman','MALE','2024-01-01')", id, actor.farm(), "PROVIDER-E2E-01");
            jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,"
                    + "initial_weight_kg,initial_health_status,created_by) "
                    + "VALUES (?,?,?,'Purchased','2026-01-01',1000,200,'HEALTHY',?)",
                    UUID.randomUUID(), actor.farm(), id, actor.user());
        });
        return id;
    }

    private JsonNode call(AbstractMockHttpServletRequestBuilder<?> request, Object body, int expected) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString());
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B request, Actor actor) {
        String ip = "provider-e2e-" + UUID.randomUUID();
        OWNED_IPS.add(ip);
        return request.header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                .with(servlet -> { servlet.setRemoteAddr(ip); return servlet; });
    }

    private long counter(Actor actor, String meter, String column) {
        assertThat(column).isIn("used", "reserved");
        return jdbc.queryForObject("SELECT coalesce(sum(" + column + "),0) FROM farm_ai_usage_buckets "
                + "WHERE farm_id=? AND meter=?", Long.class, actor.farm(), meter);
    }

    private static String key() { return YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID(); }
    private static void requireValue(String variable) {
        String value = System.getenv(variable);
        assertThat(value != null && !value.isBlank()).as("Required live configuration: " + variable).isTrue();
    }
}
