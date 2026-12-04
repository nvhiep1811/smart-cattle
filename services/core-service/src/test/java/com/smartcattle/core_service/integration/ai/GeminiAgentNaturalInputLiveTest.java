package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Capability;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Native Gemini through Core on synthetic fixtures only; never confirms or executes a proposal. */
@EnabledIfSystemProperty(named = "agent.gemini.smoke.enabled", matches = "true")
@Execution(ExecutionMode.SAME_THREAD)
@SpringBootTest(properties = {
        "app.subscription.entitlements.mode=ENFORCE",
        "APP_AGENT_ACTIONS_ENABLED=true",
        "app.ai.gateway.enabled=true",
        "app.ai.gateway.failover-enabled=false",
        "app.ai.gateway.overall-timeout=PT35S",
        "app.activity.enabled=false"
})
@AutoConfigureMockMvc
@Import(Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GeminiAgentNaturalInputLiveTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final ZoneId FARM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Set<String> RETRIABLE = Set.of(
            "AI_PROVIDER_RATE_LIMITED", "AI_PROVIDER_CIRCUIT_OPEN", "SERVICE_UNAVAILABLE", "TOO_MANY_REQUESTS");
    private static final int MAX_ATTEMPTS = 3;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;

    private record Actor(UUID user, UUID farm, String bearer) { }
    private Actor owner;

    @DynamicPropertySource
    static void bind(DynamicPropertyRegistry properties) {
        SCHEMA.bind(properties);
        String key = System.getenv("GEMINI_API_KEY");
        String model = System.getenv("GEMINI_MODEL");
        if (key == null || key.isBlank() || model == null || !model.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) {
            throw new IllegalStateException("Dedicated Gemini API key and model must be provided.");
        }
        for (Capability capability : Capability.values()) {
            String prefix = "app.ai.gateway.routes." + capability.name() + "[0].";
            properties.add(prefix + "provider", () -> "GEMINI");
            properties.add(prefix + "model", () -> model);
            properties.add(prefix + "timeout", () -> "PT30S");
            properties.add(prefix + "max-concurrent-calls", () -> 1);
        }
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @BeforeEach
    void farm() throws Exception {
        owner = register();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Đàn bò hiện có bao nhiêu con?", "Trại mình đang nuôi mấy con bò vậy?"})
    void readsTypedHerdCount(String prompt) throws Exception {
        for (String code : new String[]{"SMOKE-001", "SMOKE-002"}) {
            call(actor(post("/cattle")).header("Idempotency-Key", UUID.randomUUID()), Map.of(
                    "code", code, "breed", "Brahman", "sex", "FEMALE", "source", "Synthetic smoke",
                    "birthDate", LocalDate.now(FARM_ZONE).minusYears(2).toString(),
                    "entryDate", LocalDate.now(FARM_ZONE).minusWeeks(1).toString(),
                    "purchasePrice", 1000000, "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201);
        }
        JsonNode result = agentTurn("messages", prompt);
        assertThat(result.path("kind").asString()).isEqualTo("READ");
        assertThat(result.path("toolName").asString()).isEqualTo("herd.report");
        assertThat(result.at("/data/activeCattleCount").isIntegralNumber()).isTrue();
        assertThat(result.at("/data/activeCattleCount").asLong()).isEqualTo(2);
        assertThat(result.path("content").asString()).isNotBlank();
        System.out.printf("GEMINI_SMOKE read tool=herd.report count=2 groundedProse=%s%n",
                result.path("answered").asBoolean());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void proposesGroundedWorkForEitherHourSpelling(boolean padded) throws Exception {
        Actor worker = register();
        UUID membership = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_memberships(id, farm_id, user_id, farm_role, status, farm_display_name)
                VALUES (?, ?, ?, 'FIELD_WORKER', 'ACTIVE', 'Lô Văn A')
                """, membership, owner.farm(), worker.user());
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String prefix = padded ? "Nhờ @Lô Văn A dọn máng ăn" : "Giao việc Dọn máng ăn cho @Lô Văn A";
        String prompt = (prefix + ", bắt đầu %s %s, hạn %s %s, bận đến %s %s").formatted(
                date, padded ? "05:00" : "5:00", date, padded ? "08:00" : "8:00", date, padded ? "05:45" : "5:45");

        JsonNode result = agentTurn("action-drafts", prompt);
        assertThat(result.path("kind").asString()).as("draft message: %s", result.path("message").asString())
                .isEqualTo("PROPOSAL");
        JsonNode proposal = result.path("proposal");
        assertThat(proposal.path("toolName").asString()).isEqualTo("work_task.create");
        assertThat(proposal.path("confirmationStatus").asString()).isEqualTo("PENDING");
        assertThat(proposal.path("executionStatus").asString()).isEqualTo("NOT_EXECUTED");
        JsonNode data = proposal.path("proposedChanges");
        assertThat(data.path("assignedMembershipId").asString()).isEqualTo(membership.toString());
        assertThat(LocalDateTime.parse(data.path("scheduledAt").asString())).isEqualTo(date.atTime(5, 0));
        assertThat(LocalDateTime.parse(data.path("dueAt").asString())).isEqualTo(date.atTime(8, 0));
        assertThat(LocalDateTime.parse(data.path("busyUntil").asString())).isEqualTo(date.atTime(5, 45));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Long.class, owner.farm())).isZero();
        System.out.printf("GEMINI_SMOKE draft tool=work_task.create spelling=%s pending=true businessRows=0%n",
                padded ? "HH:mm" : "H:mm");
    }

    private JsonNode agentTurn(String channel, String prompt) throws Exception {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            String conversation = call(actor(post("/agent/conversations")), null, 201).path("id").asString();
            var builder = actor(post("/agent/conversations/{id}/" + channel, conversation))
                    .header("Idempotency-Key", YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID())
                    .header("Accept-Language", "vi");
            long start = System.nanoTime();
            MvcResult response = perform(builder, Map.of("content", prompt));
            JsonNode envelope = body(response);
            int status = response.getResponse().getStatus();
            String code = envelope.path("code").asString();
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            System.out.printf("GEMINI_SMOKE channel=%s attempt=%d http=%d code=%s elapsedMs=%d%n",
                    channel, attempt, status, code, elapsedMs);
            if (status == 201) {
                return envelope.path("data");
            }
            if (attempt == MAX_ATTEMPTS || (status != 429 && status != 503) || !RETRIABLE.contains(code)) {
                throw new AssertionError("Agent route did not complete: HTTP " + status + " (" + code + ")");
            }
            long delay = 20L * attempt;
            String retryAfter = response.getResponse().getHeader("Retry-After");
            if (retryAfter != null && retryAfter.matches("[0-9]{1,7}")) {
                delay = Math.max(delay, Long.parseLong(retryAfter));
            }
            if (delay > 60) {
                throw new AssertionError("Provider asked for a retry outside the smoke time budget: " + delay + "s");
            }
            System.out.printf("GEMINI_SMOKE backing off %ds before one fresh local conversation%n", delay);
            Thread.sleep(delay * 1000);
        }
        throw new IllegalStateException("No Agent attempt ran.");
    }

    private Actor register() throws Exception {
        String name = "geminismoke_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = call(post("/test/farms").with(request -> {
            request.setRemoteAddr(name);
            return request;
        }), Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123",
                "farmName", "Synthetic Gemini smoke " + name.substring(name.length() - 8)), 201);
        return new Actor(UUID.fromString(data.at("/user/id").asString()),
                UUID.fromString(data.at("/user/memberships/0/farmId").asString()),
                "Bearer " + data.path("token").asString());
    }

    private MockHttpServletRequestBuilder actor(MockHttpServletRequestBuilder builder) {
        return builder.header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm());
    }

    private JsonNode call(MockHttpServletRequestBuilder builder, Object payload, int status) throws Exception {
        MvcResult response = perform(builder, payload);
        JsonNode envelope = body(response);
        assertThat(response.getResponse().getStatus()).as("API code: %s", envelope.path("code").asString())
                .isEqualTo(status);
        return envelope.path("data");
    }

    private MvcResult perform(MockHttpServletRequestBuilder builder, Object payload) throws Exception {
        if (payload != null) {
            builder.contentType("application/json").content(json.writeValueAsBytes(payload));
        }
        return mvc.perform(builder).andReturn();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }
}
