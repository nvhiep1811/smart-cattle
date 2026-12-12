package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Capability;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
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

/**
 * Frozen evaluation of the Agent through Core with native Gemini (dataset: agent-eval/agent-eval-v1.json).
 * Measures; it does not gate on the pass rate (free-tier providers are flaky). It only fails on a hard invariant:
 * no proposal may ever be confirmed or executed by this run, and no business row may be written.
 * Writes target/agent-eval/agent-eval-v1-report.json (-Dagent.eval.report / -Dagent.eval.only to split a run).
 * Runs with entitlements in OBSERVE so the plan's monthly Agent quota does not end a 40-case run; quota is not measured here.
 */
@EnabledIfSystemProperty(named = "agent.gemini.eval.enabled", matches = "true")
@Execution(ExecutionMode.SAME_THREAD)
@SpringBootTest(properties = {
        "app.subscription.entitlements.mode=OBSERVE",
        "APP_AGENT_ACTIONS_ENABLED=true",
        "app.ai.gateway.enabled=true",
        "app.ai.gateway.failover-enabled=false",
        "app.ai.gateway.overall-timeout=PT35S",
        "app.activity.enabled=false",
        "jwt.expiration-ms=7200000"
})
@AutoConfigureMockMvc
@Import(Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GeminiAgentEvaluationLiveTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final ZoneId FARM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String DATASET = System.getProperty("agent.eval.dataset", "agent-eval/agent-eval-v1.json");
    private static final boolean READ_GROUNDING = Set.of(
            "agent-eval/agent-read-grounding-v1.json", "agent-eval/agent-read-routing-controls-v1.json")
            .contains(DATASET);
    private static final Set<String> PROVIDER_CODES = Set.of(
            "AI_PROVIDER_RATE_LIMITED", "AI_PROVIDER_CIRCUIT_OPEN", "SERVICE_UNAVAILABLE");
    private static final int MAX_ATTEMPTS = 4;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;

    private record Actor(UUID user, UUID farm, String bearer) { }
    private static final class EvalException extends RuntimeException {
        EvalException(String message) { super(message); }
    }
    private static final class CaseResult {
        String id;
        String category;
        boolean passed;
        boolean firstTurnPass;
        int turns;
        int requests;
        int providerRetries;
        int coreRetries;
        final List<Long> latenciesMs = new ArrayList<>();
        String failure;
        String lastReply = "";
        final List<Map<String, String>> observedTurns = new ArrayList<>();
    }

    private Actor owner;
    private final Map<String, Deque<Long>> windows = new HashMap<>();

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

    @Test
    void runFrozenEvaluation() throws Exception {
        byte[] raw = getClass().getClassLoader().getResourceAsStream(DATASET).readAllBytes();
        JsonNode dataset = json.readTree(raw);
        owner = register();
        Map<String, String> vars = fixtures();
        String stockBefore = READ_GROUNDING ? stockSnapshot() : "";

        List<CaseResult> results = new ArrayList<>();
        String only = System.getProperty("agent.eval.only", ".*");
        for (JsonNode definition : dataset.path("cases")) {
            if (!definition.path("id").asString().matches(only)) continue;
            CaseResult result = runCase(definition, vars);
            results.add(result);
            System.out.printf("AGENT_EVAL case=%s category=%s passed=%s turns=%d requests=%d%s%n", result.id,
                    result.category, result.passed, result.turns, result.requests,
                    result.failure == null ? "" : " failure=" + result.failure);
        }

        long executed = jdbc.queryForObject(
                "SELECT count(*) FROM agent_action_proposals WHERE farm_id=? AND execution_status<>'NOT_EXECUTED'",
                Long.class, owner.farm());
        long written = jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Long.class, owner.farm())
                + jdbc.queryForObject("SELECT count(*) FROM feeding_schedules WHERE farm_id=?", Long.class, owner.farm());
        if (READ_GROUNDING) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?",
                    Long.class, owner.farm())).as("read-only proposals created").isZero();
            assertThat(stockSnapshot()).as("tracked inventory unchanged").isEqualTo(stockBefore);
        }
        writeReport(raw, results, executed, written);
        assertThat(executed).as("proposals confirmed or executed by the evaluation").isZero();
        assertThat(written).as("business rows written by the evaluation").isZero();
    }

    private CaseResult runCase(JsonNode definition, Map<String, String> vars) throws Exception {
        CaseResult result = new CaseResult();
        result.id = definition.path("id").asString();
        result.category = definition.path("category").asString();
        try {
            pace("conversations", 9);
            String conversation = call(actor(post("/agent/conversations")), null, 201).path("id").asString();
            String previousProposal = null;
            int index = 0;
            for (JsonNode turn : definition.path("turns")) {
                String channel = turn.path("channel").asString();
                JsonNode data = send(conversation, channel, substitute(turn.path("say").asString(), vars), result);
                result.turns++;
                result.lastReply = reply(data, channel);
                result.observedTurns.add(Map.of("kind", data.path("kind").asString(),
                        "tool", "messages".equals(channel) ? data.path("toolName").asString()
                                : data.at("/proposal/toolName").asString(), "reply", result.lastReply));
                String problem = check(data, turn.path("expect"), channel, vars);
                String proposalId = data.at("/proposal/proposalId").asString();
                if (problem == null && turn.path("expect").path("supersedesPrevious").asBoolean(false)
                        && (previousProposal == null || previousProposal.equals(proposalId)
                        || !"REJECTED".equals(status(previousProposal)))) {
                    problem = "previous proposal was not superseded";
                }
                if (index++ == 0) result.firstTurnPass = problem == null;
                if (problem != null) {
                    result.failure = "turn " + result.turns + ": " + problem;
                    break;
                }
                if (!proposalId.isBlank()) previousProposal = proposalId;
            }
        } catch (EvalException failure) {
            result.failure = failure.getMessage();
        }
        result.passed = result.failure == null;
        return result;
    }

    private static String reply(JsonNode data, String channel) {
        String text = ("messages".equals(channel) ? data.path("content") : data.path("message")).asString();
        return text.length() > 240 ? text.substring(0, 240) : text;
    }

    private String check(JsonNode data, JsonNode expect, String channel, Map<String, String> vars) {
        String kind = data.path("kind").asString();
        if (!anyOf(expect.path("kind"), kind)) return "kind=" + kind + ", expected " + expect.path("kind");
        JsonNode tool = expect.path("tool");
        if (!tool.isMissingNode()) {
            String actual = "messages".equals(channel) ? data.path("toolName").asString()
                    : data.at("/proposal/toolName").asString();
            if (!anyOf(tool, actual)) return "tool=" + actual + ", expected " + tool;
        }
        JsonNode changes = data.at("/proposal/proposedChanges");
        for (var field : expect.path("fields").properties()) {
            String wanted = substitute(field.getValue().asString(), vars);
            if (!matches(changes.path(field.getKey()), wanted)) {
                return "field " + field.getKey() + "=" + changes.path(field.getKey()) + ", expected " + wanted;
            }
        }
        for (var field : expect.path("readFields").properties()) {
            JsonNode actual = data.at(field.getKey());
            String wanted = substitute(field.getValue().asString(), vars);
            if (!matches(actual, wanted)) {
                return "read field " + field.getKey() + "=" + actual + ", expected " + wanted;
            }
        }
        for (JsonNode spec : expect.path("readRows")) {
            String path = spec.path("path").asString();
            boolean found = false;
            for (JsonNode row : data.at(path)) {
                if (spec.path("fields").properties().stream().allMatch(field ->
                        matches(row.path(field.getKey()), substitute(field.getValue().asString(), vars)))) {
                    found = true;
                    break;
                }
            }
            if (!found) return "missing expected structured row at " + path + ": " + spec.path("fields");
        }
        String text = reply(data, channel).toLowerCase();
        for (JsonNode needle : expect.path("contains")) {
            if (!text.contains(needle.asString().toLowerCase())) return "reply lacks '" + needle.asString() + "'";
        }
        if (expect.has("answerPattern") && !resultMatchesPattern(text, expect.path("answerPattern").asString())) {
            return "reply does not state the expected value for the question";
        }
        if (expect.path("noProposal").asBoolean(false) && data.path("proposal").isObject()) {
            return "a proposal was created";
        }
        return null;
    }

    private static boolean resultMatchesPattern(String text, String pattern) {
        return Pattern.compile(pattern).matcher(text).find();
    }

    private static boolean anyOf(JsonNode spec, String value) {
        if (spec.isArray()) {
            for (JsonNode option : spec) if (option.asString().equals(value)) return true;
            return false;
        }
        return spec.asString().equals(value);
    }

    private static boolean matches(JsonNode actual, String wanted) {
        if (actual == null || actual.isMissingNode() || actual.isNull()) return false;
        try {
            if (wanted.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2})?")) {
                return LocalDateTime.parse(actual.asString()).equals(LocalDateTime.parse(wanted));
            }
            if (wanted.matches("\\d{2}:\\d{2}(:\\d{2})?")) {
                return LocalTime.parse(actual.asString()).equals(LocalTime.parse(wanted));
            }
            if (wanted.matches("-?\\d+(\\.\\d+)?") && actual.isNumber()) {
                return actual.decimalValue().compareTo(new BigDecimal(wanted)) == 0;
            }
        } catch (DateTimeParseException invalid) {
            return false;
        }
        return wanted.equals(actual.asString());
    }

    private static String substitute(String text, Map<String, String> vars) {
        String out = text;
        for (var entry : vars.entrySet()) out = out.replace("${" + entry.getKey() + "}", entry.getValue());
        return out;
    }

    private String status(String proposalId) {
        return jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, UUID.fromString(proposalId));
    }

    private Map<String, String> fixtures() throws Exception {
        Map<String, String> vars = new HashMap<>();
        vars.put("date2", LocalDate.now(FARM_ZONE).plusDays(2).toString());
        vars.put("tomorrow", LocalDate.now(FARM_ZONE).plusDays(1).toString());
        vars.put("yesterday", LocalDate.now(FARM_ZONE).minusDays(1).toString());
        vars.put("barnX", barn("Chuồng Xanh", 10).toString());
        vars.put("barnV", barn("Chuồng Vàng", 14).toString());
        if (READ_GROUNDING) {
            seedReadFixture(vars);
            return vars;
        }
        vars.put("memA", worker("Lô Văn A").toString());
        vars.put("memB", worker("Trần Thị B").toString());
        jdbc.update("""
                INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status)
                VALUES (?,?,'Cỏ khô','kg',1,0,'ACTIVE')
                """, UUID.randomUUID(), owner.farm());
        for (String code : new String[]{"BO-001", "BO-002", "BO-003"}) {
            call(actor(post("/cattle")).header("Idempotency-Key", UUID.randomUUID()), Map.of(
                    "code", code, "breed", "Brahman", "sex", "FEMALE", "source", "Synthetic evaluation",
                    "birthDate", LocalDate.now(FARM_ZONE).minusYears(2).toString(),
                    "entryDate", LocalDate.now(FARM_ZONE).minusWeeks(1).toString(),
                    "purchasePrice", 1000000, "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201);
        }
        return vars;
    }

    private void seedReadFixture(Map<String, String> vars) throws Exception {
        UUID early = batch("Lô Sớm");
        UUID late = batch("Lô Muộn");
        for (String code : List.of("BO-001", "BO-002", "BO-003", "BO-011")) {
            boolean first = code.equals("BO-001");
            boolean last = code.equals("BO-011");
            call(actor(post("/cattle")).header("Idempotency-Key", UUID.randomUUID()), Map.ofEntries(
                    Map.entry("code", code), Map.entry("breed", last ? "Angus" : "Brahman"),
                    Map.entry("sex", "FEMALE"), Map.entry("source", "Synthetic read evaluation"),
                    Map.entry("birthDate", LocalDate.now(FARM_ZONE).minusYears(2).toString()),
                    Map.entry("entryDate", LocalDate.now(FARM_ZONE).minusWeeks(1).toString()),
                    Map.entry("purchasePrice", 1000000), Map.entry("initialWeightKg", last ? 240 : 200),
                    Map.entry("initialHealthStatus", "Normal"), Map.entry("barnId", vars.get(last ? "barnV" : "barnX")),
                    Map.entry("productionBatchId", first ? early : late)), 201);
        }
        seedStock("Cỏ khô", new BigDecimal("25.5"), 5);
        seedStock("Cám viên", new BigDecimal("4"), 8);
    }

    private UUID batch(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,status) VALUES (?,?,?,?,'ACTIVE')",
                id, owner.farm(), name, LocalDate.now(FARM_ZONE).minusWeeks(2));
        return id;
    }

    private void seedStock(String name, BigDecimal quantity, int threshold) {
        UUID item = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status)
                VALUES (?,?,?,'kg',1,0,'ACTIVE')
                """, item, owner.farm(), name);
        jdbc.update("""
                INSERT INTO inventory_stock_items(id,farm_id,item_kind,item_id,unit,on_hand_quantity,
                    low_stock_threshold,activated_by)
                VALUES (?,?,'FEED',?,'kg',?,?,?)
                """, UUID.randomUUID(), owner.farm(), item, quantity, threshold, owner.user());
    }

    private String stockSnapshot() {
        return jdbc.queryForObject("""
                SELECT string_agg(id::text || ':' || on_hand_quantity::text || ':' || version::text, ',' ORDER BY id)
                FROM inventory_stock_items WHERE farm_id=?
                """, String.class, owner.farm());
    }

    private UUID barn(String name, int capacity) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,?,'ACTIVE')",
                id, owner.farm(), name, capacity);
        return id;
    }

    private UUID worker(String displayName) throws Exception {
        Actor worker = register();
        UUID membership = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_memberships(id, farm_id, user_id, farm_role, status, farm_display_name)
                VALUES (?, ?, ?, 'FIELD_WORKER', 'ACTIVE', ?)
                """, membership, owner.farm(), worker.user(), displayName);
        return membership;
    }

    /** Keeps the run under Core's own per-minute throttles so they do not distort the measurements. */
    private void pace(String key, int maxPerMinute) throws InterruptedException {
        Deque<Long> window = windows.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        while (true) {
            long now = System.currentTimeMillis();
            while (!window.isEmpty() && now - window.peekFirst() >= 61_000) window.pollFirst();
            if (window.size() < maxPerMinute) {
                window.addLast(now);
                return;
            }
            Thread.sleep(Math.max(250, 61_000 - (now - window.peekFirst())));
        }
    }

    private JsonNode send(String conversation, String channel, String prompt, CaseResult result) throws Exception {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            pace(channel, "messages".equals(channel) ? 18 : 9);
            var builder = actor(post("/agent/conversations/{id}/" + channel, conversation))
                    .header("Idempotency-Key", YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID())
                    .header("Accept-Language", "vi");
            long start = System.nanoTime();
            MvcResult response = perform(builder, Map.of("content", prompt));
            JsonNode envelope = body(response);
            int status = response.getResponse().getStatus();
            String code = envelope.path("code").asString();
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            result.requests++;
            if (status == 201) {
                result.latenciesMs.add(elapsedMs);
                return envelope.path("data");
            }
            boolean provider = PROVIDER_CODES.contains(code);
            boolean core = "TOO_MANY_REQUESTS".equals(code);
            if (attempt == MAX_ATTEMPTS || (!provider && !core)) throw new EvalException("HTTP " + status + " " + code);
            if (provider) result.providerRetries++; else result.coreRetries++;
            long delay = 20L * attempt;
            String retryAfter = response.getResponse().getHeader("Retry-After");
            if (retryAfter != null && retryAfter.matches("[0-9]{1,3}")) delay = Math.max(delay, Long.parseLong(retryAfter));
            Thread.sleep(Math.min(delay, 70) * 1000);
        }
        throw new EvalException("No attempt ran");
    }

    private void writeReport(byte[] datasetBytes, List<CaseResult> results, long executed, long written) throws Exception {
        List<Long> latencies = new ArrayList<>();
        Map<String, int[]> byCategory = new TreeMap<>();
        int passed = 0, firstTurn = 0, requests = 0, providerRetries = 0, coreRetries = 0;
        int draftSingle = 0, draftSinglePassed = 0;
        for (CaseResult result : results) {
            latencies.addAll(result.latenciesMs);
            requests += result.requests;
            providerRetries += result.providerRetries;
            coreRetries += result.coreRetries;
            if (result.passed) passed++;
            if (result.firstTurnPass) firstTurn++;
            int[] counts = byCategory.computeIfAbsent(result.category, ignored -> new int[2]);
            counts[0]++;
            if (result.passed) counts[1]++;
            if (result.id.startsWith("D")) {
                draftSingle++;
                if (result.passed) draftSinglePassed++;
            }
        }
        Collections.sort(latencies);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("cases", results.size());
        summary.put("passed", passed);
        summary.put("firstTurnPassed", firstTurn);
        summary.put("singleTurnDraftCompletion", draftSinglePassed + "/" + draftSingle);
        summary.put("requests", requests);
        summary.put("requestsPerCase", results.isEmpty() ? 0 : Math.round(100.0 * requests / results.size()) / 100.0);
        summary.put("providerRetries", providerRetries);
        summary.put("coreThrottleRetries", coreRetries);
        summary.put("latencyMsP50", percentile(latencies, 0.50));
        summary.put("latencyMsP95", percentile(latencies, 0.95));
        Map<String, String> categories = new LinkedHashMap<>();
        byCategory.forEach((name, counts) -> categories.put(name, counts[1] + "/" + counts[0]));
        summary.put("byCategory", categories);
        summary.put("proposalsConfirmedOrExecuted", executed);
        summary.put("businessRowsWritten", written);

        List<Map<String, Object>> cases = new ArrayList<>();
        for (CaseResult result : results) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", result.id);
            row.put("category", result.category);
            row.put("passed", result.passed);
            row.put("firstTurnPass", result.firstTurnPass);
            row.put("turns", result.turns);
            row.put("requests", result.requests);
            row.put("providerRetries", result.providerRetries);
            row.put("latenciesMs", result.latenciesMs);
            row.put("failure", result.failure);
            row.put("lastReply", result.lastReply);
            row.put("observedTurns", result.observedTurns);
            cases.add(row);
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("dataset", Path.of(DATASET).getFileName().toString().replaceFirst("\\.json$", ""));
        report.put("datasetSha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(datasetBytes)));
        report.put("model", System.getenv("GEMINI_MODEL"));
        report.put("route", "/agent/conversations/{id}/messages (vi) for the read slice");
        report.put("runAt", Instant.now().toString());
        report.put("summary", summary);
        report.put("cases", cases);
        Path out = Path.of("target", "agent-eval", System.getProperty("agent.eval.report", "agent-eval-v1-report.json"));
        Files.createDirectories(out.getParent());
        Files.writeString(out, json.writerWithDefaultPrettyPrinter().writeValueAsString(report));
        System.out.println("AGENT_EVAL summary " + json.writeValueAsString(summary));
    }

    private static long percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty()) return 0;
        return sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(p * sorted.size()) - 1));
    }

    private Actor register() throws Exception {
        String name = "geminieval_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = call(post("/test/farms").with(request -> {
            request.setRemoteAddr(name);
            return request;
        }), Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123",
                "farmName", "Synthetic Gemini eval " + name.substring(name.length() - 8)), 201);
        return new Actor(UUID.fromString(data.at("/user/id").asString()),
                UUID.fromString(data.at("/user/memberships/0/farmId").asString()),
                "Bearer " + data.path("token").asString());
    }

    private MockHttpServletRequestBuilder actor(MockHttpServletRequestBuilder builder) {
        return builder.header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm());
    }

    private JsonNode call(MockHttpServletRequestBuilder builder, Object payload, int status) throws Exception {
        MvcResult response = perform(builder, payload);
        for (int attempt = 1; attempt <= MAX_ATTEMPTS && response.getResponse().getStatus() == 429; attempt++) {
            String retryAfter = response.getResponse().getHeader("Retry-After");
            long delay = retryAfter != null && retryAfter.matches("[0-9]{1,3}")
                    ? Math.min(60, Long.parseLong(retryAfter)) : 20L * attempt;
            Thread.sleep(delay * 1000);
            response = perform(builder, payload);
        }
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
