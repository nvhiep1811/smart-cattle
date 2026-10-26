package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.mockito.Answers;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Bounded loopback HTTP probe, not a production-capacity or provider-latency certification. */
@EnabledIfSystemProperty(named = "farm.workload.enabled", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "server.servlet.context-path=/api/v1",
        "app.subscription.entitlements.mode=ENFORCE", "app.gemini.enabled=false",
        "app.ai.enabled=false", "app.payos.enabled=false", "app.email.outbox.delivery-enabled=false",
        "app.rate-limit.trusted-proxy-cidrs=127.0.0.1/32"
})
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AiFarmWorkloadIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final Set<String> OWNED_IDENTITIES = ConcurrentHashMap.newKeySet();
    private static final int POOL_SIZE = Integer.getInteger("farm.workload.pool-size", 4);
    private final MockMvc mvc;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final PlatformTransactionManager transactions;
    private final int port;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) AgentIntentPlanner planner;

    @Autowired
    AiFarmWorkloadIntegrationTest(MockMvc mvc, JdbcTemplate jdbc, JsonMapper json,
            PlatformTransactionManager transactions, @Value("${local.server.port}") int port) {
        this.mvc = mvc;
        this.jdbc = jdbc;
        this.json = json;
        this.transactions = transactions;
        this.port = port;
    }

    private record Actor(UUID user, UUID farm, String bearer, String ip) {}
    private record Sample(String route, int status, long nanos, JsonNode body) {}
    private record Metrics(String route, int requests, double p50Ms, double p95Ms, int serverErrors) {}

    @DynamicPropertySource
    static void isolatedConfiguration(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
        assertThat(System.getenv("SPRING_DATA_REDIS_HOST")).isEqualTo("localhost");
        assertThat(System.getenv("SPRING_DATA_REDIS_PORT")).isEqualTo("16379");
        assertThat(System.getenv("SPRING_DATA_REDIS_URL")).isNullOrEmpty();
        assertThat(System.getProperty("spring.data.redis.url")).isNullOrEmpty();
        assertThat(System.getenv("SPRING_APPLICATION_JSON")).isNullOrEmpty();
        assertThat(POOL_SIZE).as("Explicit probe pool sizes only").isIn(4, 8);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> POOL_SIZE);
        registry.add("spring.data.redis.database", () -> 15);
    }

    @BeforeAll
    static void verifyEffectiveRedisBeforeFixtures(@Autowired RedisConnectionFactory factory) {
        assertThat(factory).isInstanceOf(LettuceConnectionFactory.class);
        var configuration = ((LettuceConnectionFactory) factory).getStandaloneConfiguration();
        assertThat(configuration).isNotNull();
        assertThat(configuration.getHostName()).isEqualTo("localhost");
        assertThat(configuration.getPort()).isEqualTo(16379);
        assertThat(configuration.getDatabase()).isEqualTo(15);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc, @Autowired StringRedisTemplate redis) {
        cleanupIndependently(() -> cleanupRedis(redis), () -> SCHEMA.drop(jdbc));
        System.out.println("Farm workload cleanup: owned Redis keys removed; isolated schema dropped.");
    }

    static void cleanupIndependently(Runnable redisCleanup, Runnable schemaCleanup) {
        try {
            redisCleanup.run();
        } catch (RuntimeException | AssertionError redisError) {
            try {
                schemaCleanup.run();
            } catch (RuntimeException | AssertionError schemaError) {
                if (schemaError != redisError) redisError.addSuppressed(schemaError);
            }
            throw redisError;
        }
        schemaCleanup.run();
    }

    private static void cleanupRedis(StringRedisTemplate redis) {
        // Only identities allocated by this probe; never delete loopback IP keys or FLUSH Redis.
        for (String identity : OWNED_IDENTITIES) {
            try (var cursor = redis.scan(ScanOptions.scanOptions().match("*:" + identity + ":*").count(100).build())) {
                while (cursor.hasNext()) {
                    String key = cursor.next();
                    redis.delete(key);
                    assertThat(redis.hasKey(key)).isFalse();
                }
            }
        }
    }

    @ParameterizedTest(name = "{0} cattle, four bounded concurrent clients")
    @ValueSource(ints = {100, 500})
    void concurrentHttpReadsAndSameKeySubmissionsKeepTenantAndUsageConsistent(int count) throws Exception {
        jdbc.update("UPDATE service_plans SET entitlement_policy=jsonb_set(entitlement_policy,"
                + "'{limits,activeCattle}', '1000'::jsonb),entitlement_policy_revision=entitlement_policy_revision+1 WHERE is_default");
        Actor actor = owner();
        UUID cattle = populate(actor, count);
        // Replace only the external LLM port. Authorization, tools, ledger and persistence remain real.
        when(planner.plan(anyString(), anyList())).thenAnswer(invocation -> {
            Thread.sleep(100);
            return new AgentIntent("cattle.list", null, "WORKLOAD-0001");
        });
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            UUID conversation = UUID.fromString(expect(send(client, actor, "conversation", "/agent/conversations", "{}", null), 201)
                    .at("/data/id").asString());
            String key = YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID();
            String messagePath = "/agent/conversations/" + conversation + "/messages";
            String payload = "{\"content\":\"list WORKLOAD-0001\"}";
            List<Callable<Sample>> submits = new ArrayList<>();
            for (int i = 0; i < 4; i++) submits.add(() -> send(client, actor, "submit", messagePath, payload, key));
            List<Sample> submissionResults = parallel(submits);
            assertThat(submissionResults.stream().filter(result -> result.status() == 201).count())
                    .as("Completed submission; received HTTP/code pairs: %s", submissionResults.stream()
                            .map(result -> result.status() + "/" + result.body().path("code").asString()).toList()).isPositive();
            for (Sample result : submissionResults) {
                assertThat(result.status()).isIn(201, 409);
                if (result.status() == 409) {
                    assertThat(result.body().path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
                }
            }
            JsonNode reply = expect(send(client, actor, "replay", messagePath, payload, key), 201).path("data");
            assertThat(reply.at("/data/items/0/id").asString()).isEqualTo(cattle.toString());
            for (Sample result : submissionResults) {
                if (result.status() == 201) assertThat(result.body().path("data").path("id")).isEqualTo(reply.path("id"));
            }
            UUID operation = jdbc.queryForObject("SELECT id FROM farm_ai_operations WHERE farm_id=? AND actor_id=? AND request_key=?",
                    UUID.class, actor.farm(), actor.user(), key);
            List<String> paths = List.of("/cattle?size=20", "/cattle/" + cattle,
                    "/farms/" + actor.farm() + "/subscription/entitlements",
                    "/farms/" + actor.farm() + "/ai-requests/" + operation);
            List<String> names = List.of("cattle-page", "cattle-detail", "entitlements", "private-ai-status");
            for (int i = 0; i < paths.size(); i++) expect(send(client, actor, names.get(i), paths.get(i), null, null), 200);
            List<Callable<Sample>> reads = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                int route = i % paths.size();
                reads.add(() -> send(client, actor, names.get(route), paths.get(route), null, null));
            }
            long started = System.nanoTime();
            List<Sample> results = parallel(reads);
            long elapsed = System.nanoTime() - started;
            for (Sample result : results) {
                JsonNode body = expect(result, 200).path("data");
                switch (result.route()) {
                    case "cattle-page" -> {
                        assertThat(body.at("/page/totalElements").asInt()).isEqualTo(count);
                        assertThat(body.path("items").size()).isEqualTo(20);
                        for (JsonNode item : body.path("items")) assertThat(item.path("farmId").asString()).isEqualTo(actor.farm().toString());
                    }
                    case "cattle-detail" -> {
                        assertThat(body.path("id").asString()).isEqualTo(cattle.toString());
                        assertThat(body.path("farmId").asString()).isEqualTo(actor.farm().toString());
                    }
                    case "entitlements" -> {
                        assertThat(body.at("/usage/activeCattle").asInt()).isEqualTo(count);
                        JsonNode meter = body.at("/aiUsage/meters");
                        assertThat(meter.isArray()).isTrue();
                        assertThat(meter).anySatisfy(value -> {
                            assertThat(value.path("meter").asString()).isEqualTo("AGENT");
                            assertThat(value.path("used").asInt()).isEqualTo(1);
                            assertThat(value.path("reserved").asInt()).isZero();
                        });
                    }
                    case "private-ai-status" -> {
                        assertThat(body.path("state").asString()).isEqualTo("SUCCEEDED");
                        assertThat(body.at("/result/resourceId").asString()).isEqualTo(reply.path("id").asString());
                        assertThat(body.has("content")).isFalse();
                    }
                    default -> throw new AssertionError("Unknown workload route");
                }
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Long.class, conversation)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT used FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='AGENT'", Long.class, actor.farm())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT reserved FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='AGENT'", Long.class, actor.farm())).isZero();
            List<Metrics> metrics = names.stream().map(name -> metrics(name, results)).toList();
            System.out.println("FARM_WORKLOAD " + json.writeValueAsString(Map.of("cattle", count, "clients", 4,
                    "readRequests", results.size(), "readsPerSecond", results.size() * 1_000_000_000.0 / elapsed,
                    "readMetrics", metrics, "submissionMetrics", metrics("submit", submissionResults),
                    "used", 1, "reserved", 0, "provider", "stub", "connectionPoolSize", POOL_SIZE)));
        }
    }

    private Actor owner() throws Exception {
        String name = "farm_workload_" + UUID.randomUUID().toString().replace("-", "");
        OWNED_IDENTITIES.add(name);
        var response = mvc.perform(post("/test/farms").with(request -> { request.setRemoteAddr(name); return request; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("username", name,
                        "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        JsonNode account = json.readTree(response.getContentAsString()).path("data");
        UUID user = UUID.fromString(account.at("/user/id").asString());
        String hex = UUID.randomUUID().toString().replace("-", "");
        String ip = "fd00";
        for (int i = 0; i < 28; i += 4) ip += ":" + hex.substring(i, i + 4);
        OWNED_IDENTITIES.add(ip);
        OWNED_IDENTITIES.add("actor:" + user);
        return new Actor(user, UUID.fromString(account.at("/user/memberships/0/farmId").asString()),
                "Bearer " + account.path("token").asString(), ip);
    }

    private UUID populate(Actor actor, int count) {
        UUID first = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (int i = 1; i <= count; i++) {
                UUID id = i == 1 ? first : UUID.randomUUID();
                jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')",
                        id, actor.farm(), String.format(Locale.ROOT, "WORKLOAD-%04d", i));
                jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,"
                        + "initial_weight_kg,initial_health_status,created_by) VALUES (?,?,?,'Purchased','2026-01-01',1000,200,'HEALTHY',?)",
                        UUID.randomUUID(), actor.farm(), id, actor.user());
            }
        });
        return first;
    }

    private Sample send(HttpClient client, Actor actor, String route, String path, String payload, String key) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(15)).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm().toString()).header("X-Real-IP", actor.ip());
        if (payload != null) request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload));
        if (key != null) request.header("Idempotency-Key", key);
        long start = System.nanoTime();
        HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Sample(route, response.statusCode(), System.nanoTime() - start, json.readTree(response.body()));
    }

    private static List<Sample> parallel(List<Callable<Sample>> calls) throws Exception {
        var executor = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            var futures = calls.stream().map(call -> executor.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return call.call();
            })).toList();
            start.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            List<Sample> results = new ArrayList<>();
            for (var future : futures) {
                results.add(future.get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).as("Probe workers stopped before fixture cleanup").isTrue();
        }
    }

    private static JsonNode expect(Sample result, int status) {
        assertThat(result.status()).as("HTTP status for %s", result.route()).isEqualTo(status);
        return result.body();
    }

    private static Metrics metrics(String route, List<Sample> samples) {
        List<Sample> selected = samples.stream().filter(sample -> sample.route().equals(route)).toList();
        long[] sorted = selected.stream().mapToLong(sample -> sample.nanos()).sorted().toArray();
        return new Metrics(route, sorted.length, sorted[(int) Math.ceil(sorted.length * 0.50) - 1] / 1_000_000.0,
                sorted[(int) Math.ceil(sorted.length * 0.95) - 1] / 1_000_000.0,
                (int) selected.stream().filter(sample -> sample.status() >= 500).count());
    }
}
