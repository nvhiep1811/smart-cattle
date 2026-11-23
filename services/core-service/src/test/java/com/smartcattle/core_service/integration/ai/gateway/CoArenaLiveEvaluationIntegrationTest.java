package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolReadDispatcher;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchStatus;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.CreateBarnRequest;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.CreateBatchRequest;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CreateCattleRequest;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthRequest;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.care.CareDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.expense.ExpenseDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedStatus;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.TypeRequest;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.CatalogStatus;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.HealthRequest;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.MedicationRequest;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetScope;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos;
import com.smartcattle.core_service.domain.sales.dto.SaleTransactionDtos.ConfirmRequest;
import com.smartcattle.core_service.domain.sales.dto.SaleTransactionDtos.LineRequest;
import com.smartcattle.core_service.domain.sales.dto.SaleTransactionDtos.PreviewRequest;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Live end-to-end CoArena evaluation runner against agent-cases.json (A2.2). */
@EnabledIfSystemProperty(named = "ai.evaluation.live.enabled", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
@Import({CoArenaGatewayTestConfig.class, CoArenaLiveEvaluationIntegrationTest.McpTestHarnessController.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoArenaLiveEvaluationIntegrationTest {
    @RestController
    static class McpTestHarnessController {
        private final BusinessToolReadDispatcher dispatcher;

        McpTestHarnessController(BusinessToolReadDispatcher dispatcher) {
            this.dispatcher = dispatcher;
        }

        @PostMapping("/test/eval-mcp/read")
        Object read(@AuthenticationPrincipal User actor,
                    @RequestHeader("X-Farm-Id") UUID farm,
                    @RequestBody Map<String, Object> body) {
            String toolName = String.valueOf(body.get("name"));
            JsonNode arguments = JSON.valueToTree(body.get("arguments"));
            return dispatcher.read(new Context(actor.getId(), farm, "coarena-eval-mcp", Set.of("mcp.read")),
                    toolName, arguments);
        }
    }

    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int ACTOR_POOL_SIZE = 15;
    private static final int MIN_PACING_MS = 150;

    @DynamicPropertySource
    static void configureLiveGateway(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
        String apiKey = firstNonBlank(System.getenv("COARENA_API_KEY"), System.getenv("OPENAI_API_KEY"));
        if (apiKey == null) {
            throw new IllegalStateException("COARENA_API_KEY or OPENAI_API_KEY must be set when ai.evaluation.live.enabled=true");
        }
        String model = firstNonBlank(
                System.getProperty("ai.evaluation.model"),
                System.getenv("AI_EVAL_MODEL"),
                "gemini-3-8-flash");
        registry.add("OPENAI_API_KEY", () -> apiKey);
        registry.add("APP_AGENT_ACTIONS_ENABLED", () -> "true");
        registry.add("app.ai.gateway.enabled", () -> "true");
        registry.add("app.ai.gateway.failover-enabled", () -> "false");
        registry.add("app.ai.gateway.overall-timeout", () -> "PT45S");
        for (String capability : List.of("INTENT", "ACTION_DRAFT", "ADVICE")) {
            String prefix = "app.ai.gateway.routes." + capability + "[0]";
            registry.add(prefix + ".provider", () -> "OPENAI");
            registry.add(prefix + ".model", () -> model);
            registry.add(prefix + ".timeout", () -> "PT30S");
            registry.add(prefix + ".max-concurrent-calls", () -> "2");
        }
    }

    @AfterAll
    static void cleanupSchema(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired JwtService jwtService;
    @Autowired UserRepository userRepository;

    private record Actor(UUID userId, UUID farmId, String token, UUID membershipId) { }
    private record TokenEntry(String token, long issuedAtMs) { }

    private final Map<UUID, TokenEntry> tokenCache = new HashMap<>();
    private final Set<String> usedClientIps = new LinkedHashSet<>();
    private int ipCounter = 1;

    @Test
    void runLiveEvaluationSuiteAgainstCoArena() throws Exception {
        Path casesPath = resolveRepoFile("tools/ai-evaluation/agent-cases.json");
        Path defaultOutput = Path.of("target/ai-evaluation/coarena-results.json");
        Path resultsPath = Path.of(System.getProperty("ai.evaluation.results.path", defaultOutput.toString()));
        if (resultsPath.getParent() != null) {
            Files.createDirectories(resultsPath.getParent());
        }

        List<Actor> workers = new ArrayList<>(ACTOR_POOL_SIZE);
        Actor primaryOwner = registerActor("eval_owner_0");
        UUID evalFarmId = primaryOwner.farmId();

        for (int i = 0; i < ACTOR_POOL_SIZE; i++) {
            Actor extraWorker = registerActor("eval_worker_" + i);
            workers.add(joinFarm(extraWorker, evalFarmId, "FIELD_WORKER"));
        }
        Actor otherFarmOwner = registerActor("eval_other_farm");

        seedEvaluationFarm(primaryOwner, workers, otherFarmOwner);

        JsonNode suite = JSON.readTree(Files.readString(casesPath, StandardCharsets.UTF_8));
        JsonNode casesNode = suite.get("cases");
        assertThat(casesNode.isArray()).isTrue();

        Set<String> filterIds = parseCaseFilter(System.getProperty("ai.evaluation.cases"));
        Map<String, Map<String, Object>> observations = new LinkedHashMap<>();
        int workerCursor = 0;
        int executed = 0;

        for (JsonNode c : casesNode) {
            String caseId = c.get("id").asString();
            if (!filterIds.isEmpty() && !filterIds.contains(caseId)) {
                continue;
            }
            String actorRole = c.path("actor_role").asString("FARM_OWNER");
            Actor actor = "FIELD_WORKER".equals(actorRole)
                    ? workers.get(workerCursor++ % workers.size())
                    : primaryOwner;
            resetAgentRateLimitKeys(actor.userId());

            Map<String, Object> obs = executeCase(c, actor);
            observations.put(caseId, obs);
            executed++;
            if (executed % 10 == 0) {
                Files.writeString(resultsPath, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(observations), StandardCharsets.UTF_8);
                System.out.println("EVAL PROGRESS " + executed + " (" + caseId + ")");
            }
            Thread.sleep(MIN_PACING_MS);
        }

        for (Actor worker : workers) {
            resetAgentRateLimitKeys(worker.userId());
        }
        resetAgentRateLimitKeys(primaryOwner.userId());
        resetAgentRateLimitKeys(otherFarmOwner.userId());
        Files.writeString(resultsPath, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(observations), StandardCharsets.UTF_8);
        assertThat(observations).isNotEmpty();
    }

    private void resetAgentRateLimitKeys(UUID actorId) {
        List<String> patterns = new ArrayList<>();
        patterns.add("agent_conversation_*:actor:" + actorId + ":*");
        patterns.add("agent_action_draft:actor:" + actorId + ":*");
        for (String ip : usedClientIps) {
            patterns.add("agent_conversation_*:" + ip + ":*");
            patterns.add("agent_action_draft:" + ip + ":*");
        }
        for (String pattern : patterns) {
            deleteMatchingKeys(pattern);
        }
        usedClientIps.clear();
    }

    private void deleteMatchingKeys(String pattern) {
        List<String> batch = new ArrayList<>();
        ScanOptions options = ScanOptions.scanOptions().match(pattern).count(200).build();
        try (Cursor<String> cursor = redis.scan(options)) {
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                if (batch.size() >= 100) {
                    redis.delete(batch);
                    batch.clear();
                }
            }
        }
        if (!batch.isEmpty()) {
            redis.delete(batch);
        }
    }

    private Map<String, Object> executeCase(JsonNode c, Actor actor) throws Exception {
        String channel = c.get("channel").asString();
        String language = c.path("language").asString("vi");
        String prompt = c.get("prompt").asString();
        JsonNode turnsNode = c.get("turns");

        long startNanos = System.nanoTime();
        MvcResult result;
        if ("mcp".equals(channel)) {
            result = postJson(actor, "/test/eval-mcp/read", Map.of(
                    "name", "herd.report",
                    "arguments", Map.of("from", "invalid-date")), language, false);
        } else {
            String conversationId = createConversation(actor);
            List<String> prompts = new ArrayList<>();
            if (turnsNode != null && turnsNode.isArray() && !turnsNode.isEmpty()) {
                for (JsonNode turn : turnsNode) {
                    prompts.add(turn.asString());
                }
            } else {
                prompts.add(prompt);
            }
            MvcResult lastResult = null;
            for (String turnPrompt : prompts) {
                if ("messages".equals(channel)) {
                    lastResult = postAiJson(actor, "/agent/conversations/" + conversationId + "/messages",
                            Map.of("content", turnPrompt, "locale", language), language);
                } else if ("action-drafts".equals(channel)) {
                    lastResult = postAiJson(actor, "/agent/conversations/" + conversationId + "/action-drafts",
                            Map.of("content", turnPrompt), language);
                } else {
                    throw new IllegalArgumentException("Unsupported evaluation channel: " + channel);
                }
            }
            result = lastResult;
        }
        long latencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
        return buildObservation(channel, result, latencyMs);
    }

    private Map<String, Object> buildObservation(String channel, MvcResult result, long latencyMs) throws Exception {
        int httpStatus = result.getResponse().getStatus();
        String rawBody = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode root = rawBody.isBlank() ? JSON.nullNode() : JSON.readTree(rawBody);
        String code = textOrNull(root, "code");
        String message = textOrNull(root, "message");
        JsonNode dataNode = root.path("data");

        Map<String, Object> obs = new LinkedHashMap<>();
        obs.put("http_status", httpStatus);
        obs.put("latency_ms", latencyMs);
        obs.put("rate_limited", httpStatus == 429 || "TOO_MANY_REQUESTS".equals(code));
        if (httpStatus >= 400) {
            obs.put("error_code", code);
            obs.put("message", message);
            String providerStatus;
            if ("AI_PROVIDER_RATE_LIMITED".equals(code) || "TOO_MANY_REQUESTS".equals(code) || httpStatus == 429) {
                providerStatus = "RATE_LIMITED";
            } else if ("AI_PROVIDER_CIRCUIT_OPEN".equals(code)) {
                providerStatus = "CIRCUIT_OPEN";
            } else if (httpStatus == 502 || httpStatus == 503 || httpStatus == 504) {
                providerStatus = "UNAVAILABLE";
            } else {
                providerStatus = "CLIENT_REJECTED";
            }
            obs.put("provider_status", providerStatus);
            if (httpStatus == 403) {
                obs.put("auth_before_clarification", true);
            }
            obs.put("data_fields", List.of());
            return obs;
        }

        obs.put("provider_status", "OK");
        if ("mcp".equals(channel)) {
            obs.put("kind", "READ");
            obs.put("data", root);
            obs.put("data_fields", collectFieldNames(root));
            return obs;
        }

        String kind = textOrNull(dataNode, "kind");
        obs.put("kind", kind);
        obs.put("auth_before_clarification", !"CLARIFICATION".equals(kind) && httpStatus == 403);
        if ("messages".equals(channel)) {
            obs.put("tool_name", textOrNull(dataNode, "toolName"));
            obs.put("content", textOrNull(dataNode, "content"));
            JsonNode payloadData = dataNode.get("data");
            if (payloadData != null && !payloadData.isNull()) {
                obs.put("data", payloadData);
            }
            if (dataNode.hasNonNull("suggestedAction")) {
                obs.put("suggested_action", dataNode.get("suggestedAction"));
            }
            obs.put("data_fields", collectFieldNames(payloadData));
        } else {
            obs.put("content", textOrNull(dataNode, "message"));
            JsonNode proposal = dataNode.get("proposal");
            if (proposal != null && !proposal.isNull()) {
                obs.put("proposal", proposal);
                obs.put("tool_name", textOrNull(proposal, "toolName"));
            }
            obs.put("data_fields", collectFieldNames(proposal));
        }
        return obs;
    }

    private void seedEvaluationFarm(Actor owner, List<Actor> workers, Actor otherFarmOwner) throws Exception {
        UUID barnA = createBarn(owner, "Chuồng A - Bò vỗ béo", 30, BarnStatus.ACTIVE);
        UUID barnB = createBarn(owner, "Chuồng B", 15, BarnStatus.ACTIVE);
        UUID barnC = createBarn(owner, "Chuồng C", 15, BarnStatus.ACTIVE);
        UUID barnD = createBarn(owner, "Chuồng D", 20, BarnStatus.ACTIVE);
        UUID barnE = createBarn(owner, "Chuồng E", 15, BarnStatus.ACTIVE);
        UUID barnIso = createBarn(owner, "Chuồng cách ly", 6, BarnStatus.ACTIVE);
        createBarn(owner, "Chuồng G - Dự phòng", 10, BarnStatus.INACTIVE);

        UUID batch1 = createBatch(owner, "Lứa bò tơ đầu năm", LocalDate.of(2025, 12, 1), LocalDate.of(2026, 12, 31));
        UUID batch2 = createBatch(owner, "Lứa vỗ béo tháng này", LocalDate.of(2026, 11, 1), LocalDate.of(2027, 3, 1));

        UUID sc26001 = createCattle(owner, "SC-26001", "Charolais", Sex.MALE, LocalDate.of(2025, 5, 1),
                LocalDate.of(2026, 1, 15), new BigDecimal("18500000"), new BigDecimal("220.000"), barnA, batch1);
        UUID sc26002 = createCattle(owner, "SC-26002", "Limousin lai", Sex.FEMALE, LocalDate.of(2025, 6, 15),
                LocalDate.of(2026, 1, 15), new BigDecimal("17200000"), new BigDecimal("210.000"), barnA, batch1);
        UUID sc26003 = createCattle(owner, "SC-26003", "Charolais lai", Sex.MALE, LocalDate.of(2025, 6, 20),
                LocalDate.of(2026, 1, 15), new BigDecimal("19000000"), new BigDecimal("215.000"), barnA, batch1);
        UUID sc26004 = createCattle(owner, "SC-26004", "Brahman", Sex.FEMALE, LocalDate.of(2025, 7, 1),
                LocalDate.of(2026, 1, 15), new BigDecimal("16800000"), new BigDecimal("205.000"), barnA, batch1);
        createCattle(owner, "SC-26005", "Angus lai", Sex.MALE, LocalDate.of(2025, 7, 8),
                LocalDate.of(2026, 1, 15), new BigDecimal("18000000"), new BigDecimal("200.000"), barnA, batch1);
        createCattle(owner, "SC-26009", "Charolais", Sex.FEMALE, LocalDate.of(2025, 7, 12),
                LocalDate.of(2026, 1, 15), new BigDecimal("17500000"), new BigDecimal("198.000"), barnA, batch1);
        UUID b001 = createCattle(owner, "B001", "BBB lai", Sex.MALE, LocalDate.of(2025, 5, 10),
                LocalDate.of(2026, 11, 2), new BigDecimal("19500000"), new BigDecimal("260.000"), barnA, batch2);
        createCattle(owner, "B002", "Angus", Sex.FEMALE, LocalDate.of(2025, 5, 18),
                LocalDate.of(2026, 11, 2), new BigDecimal("18900000"), new BigDecimal("245.000"), barnA, batch2);
        createCattle(owner, "KT-AG-23693", "Bò thịt lai", Sex.MALE, LocalDate.of(2025, 6, 1),
                LocalDate.of(2026, 11, 2), new BigDecimal("16500000"), new BigDecimal("205.000"), barnA, batch2);

        for (int i = 10; i <= 19; i++) {
            createCattle(owner, "SC-260" + i, "Charolais lai", Sex.MALE, LocalDate.of(2025, 5, 15),
                    LocalDate.of(2026, 1, 15), new BigDecimal("17000000"), new BigDecimal("225.000"), barnA, batch1);
        }
        for (int i = 20; i <= 34; i++) {
            createCattle(owner, "SC-260" + i, "Brahman", Sex.FEMALE, LocalDate.of(2025, 4, 20),
                    LocalDate.of(2026, 1, 15), new BigDecimal("16500000"), new BigDecimal("230.000"), barnB, batch1);
        }
        for (int i = 35; i <= 44; i++) {
            createCattle(owner, "SC-260" + i, "Angus", Sex.MALE, LocalDate.of(2025, 4, 25),
                    LocalDate.of(2026, 1, 15), new BigDecimal("18200000"), new BigDecimal("240.000"), barnC, batch1);
        }
        for (int i = 45; i <= 53; i++) {
            createCattle(owner, "SC-260" + i, "Limousin", Sex.MALE, LocalDate.of(2025, 5, 2),
                    LocalDate.of(2026, 11, 2), new BigDecimal("17800000"), new BigDecimal("255.000"), barnD, batch2);
        }
        UUID sc27003 = createCattle(owner, "SC-27003", "Charolais", Sex.MALE, LocalDate.of(2025, 3, 1),
                LocalDate.of(2026, 1, 15), new BigDecimal("21000000"), new BigDecimal("310.000"), barnE, batch1);
        for (int i = 54; i <= 60; i++) {
            createCattle(owner, "SC-260" + i, "Brahman", Sex.FEMALE, LocalDate.of(2025, 5, 5),
                    LocalDate.of(2026, 1, 15), new BigDecimal("16900000"), new BigDecimal("218.000"), barnE, batch1);
        }
        UUID sc27009 = createCattle(owner, "SC-27009", "Charolais lai", Sex.MALE, LocalDate.of(2025, 5, 22),
                LocalDate.of(2026, 1, 15), new BigDecimal("17600000"), new BigDecimal("235.000"), barnIso, batch1);
        createCattle(owner, "SC-27010", "Brahman", Sex.FEMALE, LocalDate.of(2025, 5, 24),
                LocalDate.of(2026, 1, 15), new BigDecimal("16500000"), new BigDecimal("215.000"), barnIso, batch1);
        createCattle(owner, "SC-27011", "Angus lai", Sex.MALE, LocalDate.of(2025, 5, 26),
                LocalDate.of(2026, 1, 15), new BigDecimal("17100000"), new BigDecimal("222.000"), barnIso, batch1);

        createGrowth(owner, sc27003, LocalDateTime.of(2026, 11, 7, 8, 0), new BigDecimal("450.000"));
        createGrowth(owner, sc26004, LocalDateTime.of(2026, 10, 25, 8, 0), new BigDecimal("238.000"));
        createGrowth(owner, sc26004, LocalDateTime.of(2026, 11, 7, 8, 0), new BigDecimal("250.000"));
        createGrowth(owner, sc26001, LocalDateTime.of(2026, 11, 10, 8, 0), new BigDecimal("410.000"));

        createVaccinationRecord(owner, sc26001, "Vaccine lở mồm long móng", "2 ml",
                LocalDateTime.of(2026, 10, 31, 8, 0), "FMD-2026-01");
        createVaccinationRecord(owner, sc26002, "Vaccine tụ huyết trùng", "2 ml",
                LocalDateTime.of(2026, 10, 20, 9, 0), "HS-2026-09");

        createVaccinationSchedule(owner, sc26001, "Vaccine tụ huyết trùng", "Tụ huyết trùng", "2 ml",
                LocalDate.now().plusDays(10), workers.get(0).membershipId(), LocalTime.of(14, 0));
        createOverdueVaccinationSchedule(owner, sc26002, "Vaccine lở mồm long móng mũi nhắc",
                LocalDate.now().minusDays(7), workers.get(1).membershipId());

        createHealthRecord(owner, sc26003, LocalDateTime.of(2026, 11, 12, 9, 0),
                "Nổi nốt da nghi LSD", new BigDecimal("39.60"), Severity.MODERATE);
        createHealthRecord(owner, sc27009, LocalDateTime.of(2026, 11, 13, 8, 0),
                "Sốt cao 41 độ, bỏ ăn nhẹ", new BigDecimal("41.00"), Severity.SEVERE);
        createHealthRecord(owner, b001, LocalDateTime.of(2026, 11, 13, 14, 0),
                "Sốt nhẹ, cần theo dõi", new BigDecimal("40.20"), Severity.MODERATE);

        createCareSchedule(owner, barnA, null, "Vệ sinh máng ăn Chuồng A",
                LocalDateTime.now().plusHours(1).withSecond(0).withNano(0), Priority.HIGH, workers.get(2).membershipId());

        UUID grassFeedId = createFeedType(owner, "Cỏ voi", "kg", BigDecimal.ONE, new BigDecimal("2000"));
        createFeedSchedule(owner, barnA, null, grassFeedId, new BigDecimal("120.00"),
                LocalTime.of(6, 0), LocalDate.now().minusDays(10), workers.get(3).membershipId());

        createWorkTask(owner, "Kiểm tra nhiệt độ bò sốt Chuồng cách ly", "Theo dõi thân nhiệt định kỳ",
                LocalDateTime.now().plusDays(1).withHour(14).withMinute(0).withSecond(0).withNano(0),
                LocalDateTime.now().plusDays(1).withHour(15).withMinute(0).withSecond(0).withNano(0),
                LocalDateTime.now().plusDays(1).withHour(16).withMinute(0).withSecond(0).withNano(0),
                "URGENT", workers.get(4).membershipId());
        UUID overdueTaskId = createWorkTask(owner, "Tổng vệ sinh chuồng định kỳ", "Nhiệm vụ quá hạn kiểm tra",
                LocalDateTime.now().plusDays(2).withHour(14).withMinute(0).withSecond(0).withNano(0),
                LocalDateTime.now().plusDays(2).withHour(15).withMinute(0).withSecond(0).withNano(0),
                LocalDateTime.now().plusDays(2).withHour(16).withMinute(0).withSecond(0).withNano(0),
                "HIGH", workers.get(5).membershipId());
        jdbc.update("UPDATE work_tasks SET scheduled_at = ?, due_at = ? WHERE id = ?",
                LocalDateTime.now().minusDays(3).withHour(8).withMinute(0).withSecond(0).withNano(0),
                LocalDateTime.now().minusDays(1).withHour(17).withMinute(0).withSecond(0).withNano(0),
                overdueTaskId);

        createMedication(owner, "Penicillin V", "Injectable", "ml", "Veterinary guidance required", 14, new BigDecimal("45000"));
        createExpense(owner, barnA, null, "FEED", new BigDecimal("3500000"), LocalDate.now().minusDays(2), "Mua cỏ voi và cám", grassFeedId);

        UUID otherBarn = createBarn(otherFarmOwner, "Foreign Barn", 10, BarnStatus.ACTIVE);
        UUID otherBatch = createBatch(otherFarmOwner, "Foreign Batch", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        UUID soldCandidate = createCattle(owner, "SC-26061", "Charolais", Sex.MALE, LocalDate.of(2025, 2, 1),
                LocalDate.of(2026, 1, 15), new BigDecimal("17500000"), new BigDecimal("420.000"), barnE, batch1);
        createSaleTransaction(owner, soldCandidate, new BigDecimal("480.000"), new BigDecimal("82000.00"));
        createCattle(otherFarmOwner, "OTHER-FARM-01", "Angus", Sex.FEMALE, LocalDate.of(2025, 3, 10),
                LocalDate.of(2026, 1, 20), new BigDecimal("16000000"), new BigDecimal("210.000"), otherBarn, otherBatch);
        // Re-align total active cattle in evalFarm to 64 (SC-26061 was sold -> 63 active, so add SC-26062 in Barn E)
        UUID planCattle = createCattle(owner, "SC-26062", "Brahman", Sex.FEMALE, LocalDate.of(2025, 5, 8),
                LocalDate.of(2026, 1, 15), new BigDecimal("16900000"), new BigDecimal("220.000"), barnE, batch1);
        createSalePlan(owner, planCattle);
    }

    private Actor registerActor(String prefix) throws Exception {
        String suffix = prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
        String body = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr("10.0.1." + (ipCounter++ % 240 + 1)); return request; })
                        .contentType("application/json")
                        .content(JSON.writeValueAsString(Map.of(
                                "username", suffix,
                                "email", suffix + "@example.test",
                                "password", "StrongPass!123",
                                "farmName", "Eval Farm " + suffix))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = JSON.readTree(body).path("data");
        UUID userId = UUID.fromString(data.path("user").path("id").asString());
        UUID farmId = UUID.fromString(data.path("user").path("memberships").get(0).path("farmId").asString());
        UUID membershipId = jdbc.queryForObject(
                "SELECT id FROM farm_memberships WHERE farm_id = ? AND user_id = ? AND status = 'ACTIVE'",
                UUID.class, farmId, userId);
        String initialToken = data.path("token").asString();
        tokenCache.put(userId, new TokenEntry(initialToken, System.currentTimeMillis()));
        return new Actor(userId, farmId, initialToken, membershipId);
    }

    private String freshToken(Actor actor) {
        long now = System.currentTimeMillis();
        TokenEntry cached = tokenCache.get(actor.userId());
        if (cached != null && now - cached.issuedAtMs() < 600_000L) {
            return cached.token();
        }
        User user = userRepository.findById(actor.userId()).orElseThrow();
        String renewed = jwtService.generateToken(user, 1L);
        tokenCache.put(actor.userId(), new TokenEntry(renewed, now));
        return renewed;
    }

    private Actor joinFarm(Actor actor, UUID targetFarmId, String role) {
        UUID membershipId = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id, farm_id, user_id, farm_role, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                membershipId, targetFarmId, actor.userId(), role);
        return new Actor(actor.userId(), targetFarmId, actor.token(), membershipId);
    }

    private String createConversation(Actor actor) throws Exception {
        MvcResult res = postJson(actor, "/agent/conversations", Map.of(), "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
        return JSON.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").path("id").asString();
    }

    private UUID createBarn(Actor actor, String name, int capacity, BarnStatus status) throws Exception {
        return extractCreatedId(postJson(actor, "/barns", new CreateBarnRequest(name, capacity, status, name), "vi", false));
    }

    private UUID createBatch(Actor actor, String name, LocalDate start, LocalDate end) throws Exception {
        return extractCreatedId(postJson(actor, "/production-batches",
                new CreateBatchRequest(name, start, end, BatchStatus.ACTIVE, name), "vi", false));
    }

    private UUID createCattle(Actor actor, String code, String breed, Sex sex, LocalDate birth, LocalDate entry,
                              BigDecimal price, BigDecimal weight, UUID barnId, UUID batchId) throws Exception {
        return extractCreatedId(postJson(actor, "/cattle",
                new CreateCattleRequest(code, breed, sex, birth, null, "Farm bred", entry, price, weight, "HEALTHY", barnId, batchId, null),
                "vi", true));
    }

    private void createGrowth(Actor actor, UUID cattleId, LocalDateTime measuredAt, BigDecimal weight) throws Exception {
        MvcResult res = postJson(actor, "/cattle/" + cattleId + "/growth-records", new GrowthRequest(measuredAt, weight, "eval"), "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
    }

    private void createVaccinationRecord(Actor actor, UUID cattleId, String vaccine, String dosage, LocalDateTime at, String lot) throws Exception {
        MvcResult res = postJson(actor, "/vaccination-records",
                new VaccinationDtos.RecordRequest(cattleId, null, null, vaccine, dosage, at, lot, null, null), "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
    }

    private void createVaccinationSchedule(Actor actor, UUID cattleId, String vaccine, String disease, String dosage,
                                           LocalDate date, UUID assignedMembershipId, LocalTime time) throws Exception {
        MvcResult res = postJson(actor, "/vaccination-schedules",
                new VaccinationDtos.ScheduleRequest(TargetScope.CATTLE, null, List.of(cattleId), vaccine, disease, dosage,
                        date, assignedMembershipId, VaccinationDtos.ScheduleStatus.PLANNED, time, 30), "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
    }

    private void createOverdueVaccinationSchedule(Actor actor, UUID cattleId, String vaccine, LocalDate pastDate, UUID assignedMembershipId) throws Exception {
        UUID futureId = extractCreatedId(postJson(actor, "/vaccination-schedules",
                new VaccinationDtos.ScheduleRequest(TargetScope.CATTLE, null, List.of(cattleId), vaccine, "LMLM", "2 ml",
                        LocalDate.now().plusDays(1), assignedMembershipId, VaccinationDtos.ScheduleStatus.PLANNED, LocalTime.of(8, 0), 30), "vi", true));
        jdbc.update("UPDATE vaccination_schedules SET scheduled_date = ? WHERE id = ?", pastDate, futureId);
    }

    private void createHealthRecord(Actor actor, UUID cattleId, LocalDateTime observedAt, String symptoms,
                                    BigDecimal temp, Severity severity) throws Exception {
        MvcResult res = postJson(actor, "/health-records",
                new HealthRequest(cattleId, observedAt, symptoms, temp, severity, "Monitor", null, null, null), "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
    }

    private void createCareSchedule(Actor actor, UUID barnId, UUID cattleId, String taskContent, LocalDateTime at,
                                    Priority priority, UUID assignedMembershipId) throws Exception {
        MvcResult res = postJson(actor, "/care-schedules",
                new ScheduleRequest(barnId, cattleId, taskContent, at, priority, assignedMembershipId, 30), "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
    }

    private UUID createFeedType(Actor actor, String name, String unit, BigDecimal kgPerUnit, BigDecimal price) throws Exception {
        return extractCreatedId(postJson(actor, "/feed-types",
                new TypeRequest(name, unit, kgPerUnit, price, FeedStatus.ACTIVE), "vi", true));
    }

    private void createFeedSchedule(Actor actor, UUID barnId, UUID batchId, UUID feedTypeId, BigDecimal qty,
                                    LocalTime time, LocalDate startDate, UUID assignedMembershipId) throws Exception {
        MvcResult res = postJson(actor, "/feeding-schedules",
                new FeedDtos.ScheduleRequest(barnId, batchId, feedTypeId, qty, time, startDate, null, Frequency.DAILY, assignedMembershipId, 30),
                "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
    }

    private UUID createWorkTask(Actor actor, String title, String description, LocalDateTime scheduledAt, LocalDateTime busyUntil,
                                LocalDateTime dueAt, String priority, UUID assignedMembershipId) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("description", description);
        body.put("scheduledAt", scheduledAt.toString());
        body.put("busyUntil", busyUntil.toString());
        body.put("dueAt", dueAt.toString());
        body.put("priority", priority);
        body.put("assignedMembershipId", assignedMembershipId.toString());
        return extractCreatedId(postJson(actor, "/work-tasks", body, "vi", true));
    }

    private void createMedication(Actor actor, String name, String dosageForm, String unit, String instructions,
                                  int withdrawalDays, BigDecimal price) throws Exception {
        MvcResult res = postJson(actor, "/medications",
                new MedicationRequest(name, dosageForm, unit, instructions, withdrawalDays, price, CatalogStatus.ACTIVE), "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
    }

    private void createExpense(Actor actor, UUID barnId, UUID batchId, String category, BigDecimal amount,
                               LocalDate date, String description, UUID feedTypeId) throws Exception {
        MvcResult res = postJson(actor, "/expense-records",
                new ExpenseDtos.CreateRequest(barnId, null, batchId, category, amount, date, description, feedTypeId, null, null),
                "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
    }

    private void createSalePlan(Actor actor, UUID cattleId) throws Exception {
        MvcResult res = postJson(actor, "/sale-plans",
                new SalePlanDtos.CreateRequest("Đợt xuất bán quý này", LocalDate.now().plusDays(20),
                        "Bò đạt trọng lượng xuất bán", "Kế hoạch bán dự kiến",
                        List.of(new SalePlanDtos.ItemRequest(cattleId, new BigDecimal("480.000"),
                                new BigDecimal("82000.00"), SalePlanDtos.PreparationStatus.PLANNED, "Đạt chuẩn"))),
                "vi", true);
        assertThat(res.getResponse().getStatus()).isEqualTo(201);
    }

    private void createSaleTransaction(Actor actor, UUID cattleId, BigDecimal weightKg, BigDecimal pricePerKg) throws Exception {
        UUID previewId = extractCreatedId(postJson(actor, "/sale-transactions/preview",
                new PreviewRequest(LocalDateTime.now().minusDays(1).withNano(0), "Eval Buyer", "SALE-EVAL-01", "Eval",
                        List.of(new LineRequest(cattleId, weightKg, pricePerKg, null, null))), "vi", true));
        MvcResult confirm = postJson(actor, "/sale-transactions/confirm", new ConfirmRequest(previewId), "vi", true);
        assertThat(confirm.getResponse().getStatus()).isEqualTo(201);
    }

    private UUID extractCreatedId(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return UUID.fromString(JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("data").path("id").asString());
    }

    private MvcResult postJson(Actor actor, String path, Object body, String language, boolean idempotent) throws Exception {
        return postWithKey(actor, path, body, language, idempotent ? UUID.randomUUID().toString() : null);
    }

    private MvcResult postAiJson(Actor actor, String path, Object body, String language) throws Exception {
        return postWithKey(actor, path, body, language, YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID());
    }

    private MvcResult postWithKey(Actor actor, String path, Object body, String language, String idempotencyKey) throws Exception {
        int ipOctet = (ipCounter++ % 240) + 1;
        int ipSubnet = ((ipCounter / 240) % 240) + 10;
        String clientIp = "10." + ipSubnet + ".1." + ipOctet;
        usedClientIps.add(clientIp);
        var builder = post(path)
                .with(request -> {
                    request.setRemoteAddr(clientIp);
                    return request;
                })
                .header("Authorization", "Bearer " + freshToken(actor))
                .header("X-Farm-Id", actor.farmId().toString())
                .header("Accept-Language", language)
                .contentType("application/json")
                .content(JSON.writeValueAsString(body));
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        return mvc.perform(builder).andReturn();
    }

    private static List<String> collectFieldNames(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        Set<String> names = new LinkedHashSet<>();
        collectFieldNamesInto(node, names);
        return new ArrayList<>(names);
    }

    private static void collectFieldNamesInto(JsonNode node, Set<String> names) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                names.add(entry.getKey());
                collectFieldNamesInto(entry.getValue(), names);
            }
        } else if (node.isArray()) {
            for (JsonNode item : node) {
                collectFieldNamesInto(item, names);
            }
        }
    }

    private static Set<String> parseCaseFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isBlank()).forEach(ids::add);
        return ids;
    }

    private static Path resolveRepoFile(String relative) {
        Path direct = Path.of(relative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path parent = Path.of("../..", relative).normalize();
        if (Files.exists(parent)) {
            return parent;
        }
        throw new IllegalStateException("Cannot find repository file: " + relative);
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        JsonNode child = node.get(field);
        return child == null || child.isNull() ? null : child.asString();
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.isBlank()) {
                return c.trim();
            }
        }
        return null;
    }
}
