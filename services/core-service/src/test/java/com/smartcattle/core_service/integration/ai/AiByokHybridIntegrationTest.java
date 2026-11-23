package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.integration.ai.gateway.ByokLoopbackProviderFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static com.smartcattle.core_service.integration.ai.gateway.ByokLoopbackProviderFixture.Phase.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Exercise authority/fallback, not cold SDK or SQL callback latency under a full-suite load.
// Dedicated gateway tests retain strict deadline and hidden-retry assertions.
@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true",
        "app.ai.gateway.enabled=true", "app.ai.gateway.failover-enabled=true", "app.ai.gateway.overall-timeout=PT30S",
        "app.ai.credentials.enabled=true", "app.ai.credentials.hybrid-enabled=true", "OPENAI_API_KEY=platform-fixture-key"})
@AutoConfigureMockMvc
@Import({AiMeteredAgentHttpTestDatabase.Readiness.class, ByokLoopbackProviderFixture.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AiByokHybridIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final Path DIRECTORY = directory();
    private static Path directory() {
        try { var dir = Files.createTempDirectory("byok-native-fixture-"); Files.writeString(dir.resolve("key"), Base64.getEncoder().encodeToString(new byte[32])); return dir; }
        catch (Exception error) { throw new IllegalStateException("Fixture unavailable"); }
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
        registry.add("app.ai.credentials.active-key-id", () -> "current");
        registry.add("app.ai.credentials.key-files.current", () -> DIRECTORY.resolve("key").toString());
        for (String capability : new String[]{"INTENT", "ACTION_DRAFT", "ADVICE"}) {
            String prefix = "app.ai.gateway.routes." + capability + "[0].";
            registry.add(prefix + "provider", () -> "OPENAI"); registry.add(prefix + "model", () -> "fixture-model");
            registry.add(prefix + "timeout", () -> "PT10S"); registry.add(prefix + "max-concurrent-calls", () -> "4");
        }
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc); Files.deleteIfExists(DIRECTORY.resolve("key")); Files.deleteIfExists(DIRECTORY);
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @Autowired ByokLoopbackProviderFixture.Server server;
    record Actor(UUID user, UUID farm, String bearer) { }
    private Actor actor;
    private UUID conversation;
    @BeforeEach void fixture() throws Exception {
        server.reset(); actor = owner();
        conversation = UUID.fromString(call(as(post("/agent/conversations"), actor), null, 201).at("/data/id").asString());
    }
    private Actor owner() throws Exception {
        String name = "byok_" + UUID.randomUUID().toString().replace("-", "");
        var account = call(post("/test/farms").with(req -> { req.setRemoteAddr(name); return req; }),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201).path("data");
        return new Actor(UUID.fromString(account.at("/user/id").asString()), UUID.fromString(account.at("/user/memberships/0/farmId").asString()), "Bearer " + account.path("token").asString());
    }
    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor selected) {
        return request.secure(true).header("Authorization", selected.bearer()).header("X-Farm-Id", selected.farm())
                .with(req -> { req.setRemoteAddr("byok-request-" + UUID.randomUUID()); return req; });
    }
    private JsonNode call(MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
    private void configure(Actor selected, String mode, String key) throws Exception {
        call(as(put("/farms/{farm}/ai-provider-keys/OPENAI", selected.farm()), selected), Map.of("key", key, "expectedRevision", 0), 200);
        call(as(put("/farms/{farm}/ai-settings", selected.farm()), selected), Map.of("mode", mode, "expectedRevision", 1, "platformFallbackConsent", mode.equals("HYBRID")), 200);
    }
    private JsonNode message(String key, int expected) throws Exception {
        return call(as(post("/agent/conversations/{id}/messages", conversation), actor).header("Idempotency-Key", key), Map.of("content", "Liệt kê chuồng"), expected);
    }
    private String key() { return YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID(); }
    private long used() { return jdbc.queryForObject("SELECT coalesce(sum(used),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='AGENT'", Long.class, actor.farm()); }
    @Test void sameRequestReplayDoesNotRedispatchOrCreateUnapprovedWork() throws Exception {
        configure(actor, "BYOK", "farm-fixture-key");
        long before = jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Long.class, actor.farm());
        String key = key(); var first = message(key, 201);
        assertThat(first.toString()).contains("Đây là thông tin chuồng nuôi đã ghi nhận.");
        assertThat(server.phases).containsExactly(INTENT, READ_ANSWER);
        assertThat(message(key, 201)).isEqualTo(first);
        assertThat(server.phases).containsExactly(INTENT, READ_ANSWER);
        assertThat(server.keys).containsExactly("Bearer farm-fixture-key", "Bearer farm-fixture-key");
        assertThat(used()).isEqualTo(1);
        String draftKey = key();
        var draft = call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor).header("Idempotency-Key", draftKey), Map.of("content", "Tạo lịch chăm sóc"), 201);
        assertThat(draft.toString()).doesNotContain("farm-fixture-key", "encrypted_key");
        assertThat(server.phases).containsExactly(INTENT, READ_ANSWER, ACTION_DRAFT);
        assertThat(server.keys).containsExactly("Bearer farm-fixture-key", "Bearer farm-fixture-key", "Bearer farm-fixture-key");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(before);
        assertThat(server.bodies).allSatisfy(body -> assertThat(body).doesNotContain("farm-fixture-key", "platform-fixture-key"));
    }
    @Test void twoFarmsSameModelNeverShareKeysOrMetadata() throws Exception {
        configure(actor, "BYOK", "farm-a-fixture-key"); var firstActor = actor;
        message(key(), 201);
        actor = owner(); configure(actor, "BYOK", "farm-b-fixture-key");
        conversation = UUID.fromString(call(as(post("/agent/conversations"), actor), null, 201).at("/data/id").asString());
        message(key(), 201);
        assertThat(server.phases).containsExactly(INTENT, READ_ANSWER, INTENT, READ_ANSWER);
        assertThat(server.keys).containsExactly("Bearer farm-a-fixture-key", "Bearer farm-a-fixture-key",
                "Bearer farm-b-fixture-key", "Bearer farm-b-fixture-key");
        call(get("/farms/{id}/ai-settings", firstActor.farm()).secure(true).header("Authorization", actor.bearer()).header("X-Farm-Id", firstActor.farm()), null, 403);
    }
    @Test void nativeIntentAndGeneratedAdviceShareFarmKeyAndOneQuotaReceipt() throws Exception {
        configure(actor, "BYOK", "farm-fixture-key"); server.adviceIntent = true;
        String key = key(); var response = message(key, 201);
        assertThat(response.path("data").toString()).contains("GENERATED");
        assertThat(server.keys).containsExactly("Bearer farm-fixture-key", "Bearer farm-fixture-key");
        assertThat(used()).isEqualTo(1);
        assertThat(message(key, 201)).isEqualTo(response);
        assertThat(server.keys).hasSize(2);
    }
    @Test void revokedKeyAfterNativeIntentNeverDispatchesAdviceOrGroundedSuccess() throws Exception {
        configure(actor, "BYOK", "farm-fixture-key"); server.adviceIntent = true;
        server.afterIntent = () -> {
            jdbc.update("UPDATE farm_ai_provider_keys SET revision=revision+1,status='REVOKED',encrypted_key=NULL,wrapping_key_id=NULL WHERE farm_id=?", actor.farm());
            jdbc.update("UPDATE farm_ai_policies SET revision=revision+1 WHERE farm_id=?", actor.farm());
        };
        message(key(), 409);
        assertThat(server.keys).containsExactly("Bearer farm-fixture-key");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Long.class, conversation)).isZero();
    }
    @Test void consentedTransientFallbackChargesOneRequestButWrongKeyNeverFallsBack() throws Exception {
        configure(actor, "HYBRID", "farm-fixture-key"); server.farmStatus = 500;
        message(key(), 201);
        assertThat(server.phases).containsExactly(INTENT, INTENT, READ_ANSWER, READ_ANSWER);
        assertThat(server.keys).containsExactly("Bearer farm-fixture-key", "Bearer platform-fixture-key",
                "Bearer farm-fixture-key", "Bearer platform-fixture-key");
        assertThat(used()).isEqualTo(1);
        server.reset(); server.farmStatus = 401;
        message(key(), 503);
        assertThat(server.phases).containsExactly(INTENT);
        assertThat(server.keys).containsExactly("Bearer farm-fixture-key");
    }
    @ParameterizedTest @CsvSource({"POLICY,409", "KEY,409", "MEMBERSHIP,403"})
    void authorityChangeBeforeFallbackStopsSecondDispatchAndSuccess(String change, int expected) throws Exception {
        configure(actor, "HYBRID", "farm-fixture-key"); server.farmStatus = 500;
        server.afterFarmFailure = () -> {
            if (change.equals("MEMBERSHIP")) jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
            else {
                if (change.equals("KEY")) jdbc.update("UPDATE farm_ai_provider_keys SET revision=revision+1,status='REVOKED',encrypted_key=NULL,wrapping_key_id=NULL WHERE farm_id=?", actor.farm());
                jdbc.update("UPDATE farm_ai_policies SET revision=revision+1 WHERE farm_id=?", actor.farm());
            }
        };
        message(key(), expected);
        assertThat(server.keys).containsExactly("Bearer farm-fixture-key");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=? AND role='ASSISTANT'", Long.class, conversation)).isZero();
    }
}
