package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Capability;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    @ParameterizedTest
    @ValueSource(strings = {
            "Trại mình có những chuồng nào?",
            "Cho mình xem danh sách các khu chuồng của trại."
    })
    void readsBarnsForNaturalParaphrases(String prompt) throws Exception {
        createBarn("Chuồng Xanh", 10);
        createBarn("Chuồng Vàng", 14);

        JsonNode result = agentTurn("messages", prompt);
        assertThat(result.path("kind").asString()).isEqualTo("READ");
        assertThat(result.path("toolName").asString()).isEqualTo("barn.list");
        JsonNode items = result.at("/data/items");
        assertThat(items.isArray()).isTrue();
        assertThat(items.size()).isEqualTo(2);
        Map<String, Integer> capacities = new HashMap<>();
        for (JsonNode item : items) {
            assertThat(item.path("capacity").isIntegralNumber()).isTrue();
            capacities.put(item.path("name").asString(), item.path("capacity").asInt());
        }
        assertThat(capacities).containsExactlyInAnyOrderEntriesOf(Map.of("Chuồng Xanh", 10, "Chuồng Vàng", 14));
        assertThat(proposalCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void proposesFeedingWithBothDecimalSpellings(boolean conversational) throws Exception {
        UUID barn = createBarn("Chuồng Xanh", 10);
        createBarn("Chuồng Vàng", 14);
        UUID feed = createHay();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String prompt = conversational
                ? "Cho Chuồng Xanh ăn 2,5 kg Cỏ khô vào %s 7:30, chỉ một lần trong 30 phút.".formatted(date)
                : "Lập lịch cho ăn cho Chuồng Xanh với 2.5 kg Cỏ khô vào %s 07:30, một lần trong 30 phút.".formatted(date);

        assertPendingFeeding(agentTurn("action-drafts", prompt), barn, feed, date, "2.5");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Chuồng Xanh. | 2.5",
            "Chuồng Xanh nhé, đổi sang 3,5 kg. | 3.5",
            "Chuồng Xanh hay Chuồng Vàng đều được. |"
    })
    void handlesFeedingTargetFollowupsInTheSameConversation(String reply, String expectedQuantity) throws Exception {
        UUID barn = createBarn("Chuồng Xanh", 10);
        createBarn("Chuồng Vàng", 14);
        UUID feed = createHay();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String conversation = newConversation();

        assertFeedingTargetClarification(agentTurn(conversation, "action-drafts", feedingWithoutTarget(date)));
        JsonNode followup = agentTurn(conversation, "action-drafts", reply);
        if (expectedQuantity == null) {
            assertFeedingTargetClarification(followup);
        } else {
            assertPendingFeeding(followup, barn, feed, date, expectedQuantity);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Lô Văn A đang có những việc gì?", "Việc dọn máng ăn đã giao cho ai chưa?"})
    void lookupOfExistingWorkIsNotTreatedAsAnAssignment(String prompt) throws Exception {
        addWorker("Lô Văn A");
        JsonNode result = agentTurn("messages", prompt);
        assertThat(result.path("kind").asString()).isEqualTo("READ");
        assertThat(result.path("toolName").asString()).startsWith("work.");
        assertThat(proposalCount()).isZero();
        assertThat(workCount()).isZero();
    }

    @Test
    void ownerChecksScheduleThenRevisesOnlyTheDeadlineWithoutExecuting() throws Exception {
        UUID member = addWorker("Mai QA");
        LocalDate day = LocalDate.now(FARM_ZONE).plusDays(2);
        String conversation = newConversation();
        var schedule = once(conversation, "messages",
                "Ngày " + day + " ai không trùng lịch từ 14:00 tới 14:30?");
        assertThat(schedule.path("toolName").asString()).isEqualTo("work.availability");
        assertThat(schedule.path("content").asString()).contains("14:00", "14:30");
        assertThat(schedule.at("/data/items")).anyMatch(row ->
                member.toString().equals(row.path("membershipId").asString())
                        && row.path("availabilityVerified").asBoolean()
                        && "AVAILABLE".equals(row.path("state").asString()));
        Thread.sleep(8000);
        String date = day.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        var initial = once(conversation, "action-drafts", "Nhờ thành viên " + member
                + " dọn máng ăn, bắt đầu " + date + " lúc 14:00, dự kiến xong " + date
                + " lúc 14:30, hạn " + date + " lúc 14:45.");
        assertThat(initial.path("kind").asString()).isEqualTo("PROPOSAL");
        Thread.sleep(8000);
        var revised = once(conversation, "action-drafts", "Dời hạn thêm 15 phút");
        var changes = revised.at("/proposal/proposedChanges");
        assertThat(changes.path("assignedMembershipId").asString()).isEqualTo(member.toString());
        assertThat(changes.path("scheduledAt").asString()).startsWith(day + "T14:00");
        assertThat(changes.path("busyUntil").asString()).startsWith(day + "T14:30");
        assertThat(changes.path("dueAt").asString()).startsWith(day + "T15:00");
        assertThat(workCount()).isZero();
    }

    private JsonNode once(String conversation, String channel, String prompt) throws Exception {
        var request = actor(post("/agent/conversations/{id}/" + channel, conversation))
                .header("Idempotency-Key", YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID())
                .header("Accept-Language", "vi");
        MvcResult response = perform(request, Map.of("content", prompt));
        JsonNode envelope = body(response);
        int status = response.getResponse().getStatus();
        System.out.printf("GEMINI_SMOKE channel=%s http=%d code=%s%n", channel, status, envelope.path("code").asString());
        assertThat(status).isEqualTo(201);
        return envelope.path("data");
    }

    @Test
    void doesNotGuessBetweenTwoWorkersWithTheSameName() throws Exception {
        addWorker("Lô Văn A");
        addWorker("Lô Văn A");
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        JsonNode result = agentTurn("action-drafts",
                "Nhờ @Lô Văn A dọn máng ăn, bắt đầu %s 05:00, hạn %s 08:00".formatted(date, date));
        assertThat(result.path("kind").asString()).as("message: %s", result.path("message").asString())
                .isNotEqualTo("PROPOSAL");
        assertThat(proposalCount()).isZero();
        assertThat(workCount()).isZero();
    }

    @Test
    void correctionAfterAProposalNeverWritesAndALaterLookupStillWorks() throws Exception {
        UUID membership = addWorker("Lô Văn A");
        createBarn("Chuồng Xanh", 10);
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);
        String conversation = newConversation();

        JsonNode first = agentTurn(conversation, "action-drafts",
                "Nhờ @Lô Văn A dọn máng ăn, bắt đầu %s 05:00, hạn %s 08:00, bận đến %s 05:45"
                        .formatted(date, date, date));
        assertThat(first.path("kind").asString()).as("message: %s", first.path("message").asString())
                .isEqualTo("PROPOSAL");

        // A completed proposal closes the draft context, so a later deadline edit is a new request. Known gap:
        // the Agent then asks for every field again instead of revising the pending proposal. Pin the safe outcome.
        JsonNode corrected = agentTurn(conversation, "action-drafts", "À, đổi hạn chót sang 9:00 nhé.");
        System.out.printf("GEMINI_SMOKE correction-after-proposal kind=%s%n", corrected.path("kind").asString());
        if ("PROPOSAL".equals(corrected.path("kind").asString())) {
            JsonNode changes = corrected.path("proposal").path("proposedChanges");
            assertThat(changes.path("assignedMembershipId").asString()).isEqualTo(membership.toString());
            assertThat(LocalDateTime.parse(changes.path("dueAt").asString())).isEqualTo(date.atTime(9, 0));
        }
        assertThat(workCount()).isZero();

        JsonNode lookup = agentTurn(conversation, "messages", "Trại mình có những chuồng nào?");
        assertThat(lookup.path("kind").asString()).isEqualTo("READ");
        assertThat(lookup.path("toolName").asString()).isEqualTo("barn.list");
        assertThat(workCount()).isZero();
    }

    private UUID addWorker(String displayName) throws Exception {
        Actor worker = register();
        UUID membership = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_memberships(id, farm_id, user_id, farm_role, status, farm_display_name)
                VALUES (?, ?, ?, 'FIELD_WORKER', 'ACTIVE', ?)
                """, membership, owner.farm(), worker.user(), displayName);
        return membership;
    }

    private long workCount() {
        return jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Long.class, owner.farm());
    }

    private void assertPendingFeeding(JsonNode result, UUID barn, UUID feed, LocalDate date, String quantity) {
        assertThat(result.path("kind").asString()).as("draft message: %s", result.path("message").asString())
                .isEqualTo("PROPOSAL");
        JsonNode proposal = result.path("proposal");
        assertThat(proposal.path("toolName").asString()).isEqualTo("feeding_schedule.create");
        assertThat(proposal.path("confirmationStatus").asString()).isEqualTo("PENDING");
        assertThat(proposal.path("executionStatus").asString()).isEqualTo("NOT_EXECUTED");
        JsonNode changes = proposal.path("proposedChanges");
        assertThat(changes.path("barnId").asString()).isEqualTo(barn.toString());
        assertThat(changes.path("feedTypeId").asString()).isEqualTo(feed.toString());
        assertThat(changes.path("plannedQuantity").isNumber()).isTrue();
        assertThat(changes.path("plannedQuantity").decimalValue()).isEqualByComparingTo(quantity);
        assertThat(LocalTime.parse(changes.path("scheduledTime").asString())).isEqualTo(LocalTime.of(7, 30));
        assertThat(changes.path("startDate").asString()).isEqualTo(date.toString());
        assertThat(changes.path("endDate").asString()).isEqualTo(date.toString());
        assertThat(changes.path("frequency").asString()).isEqualTo("ONCE");
        assertThat(changes.path("durationMinutes").asInt()).isEqualTo(30);
        assertThat(proposalCount()).isEqualTo(1);
        assertNoFeedingSchedule();
    }

    @Test
    void asksForFeedingTargetInsteadOfChoosingABarn() throws Exception {
        createBarn("Chuồng Xanh", 10);
        createBarn("Chuồng Vàng", 14);
        createHay();
        LocalDate date = LocalDate.now(FARM_ZONE).plusDays(2);

        assertFeedingTargetClarification(agentTurn("action-drafts", feedingWithoutTarget(date)));
    }

    private static String feedingWithoutTarget(LocalDate date) {
        return "Lập lịch cho ăn 2,5 kg Cỏ khô vào %s 07:30, một lần trong 30 phút.".formatted(date);
    }

    private void assertFeedingTargetClarification(JsonNode result) {
        assertThat(result.path("kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(result.path("message").asString()).containsIgnoringCase("chuồng").containsIgnoringCase("lô");
        assertThat(result.path("proposal").isMissingNode() || result.path("proposal").isNull()).isTrue();
        assertThat(proposalCount()).isZero();
        assertNoFeedingSchedule();
    }

    private UUID createBarn(String name, int capacity) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,?,'ACTIVE')",
                id, owner.farm(), name, capacity);
        return id;
    }

    private UUID createHay() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status)
                VALUES (?,?,'Cỏ khô','kg',1,0,'ACTIVE')
                """, id, owner.farm());
        return id;
    }

    private long proposalCount() {
        return jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?",
                Long.class, owner.farm());
    }

    private void assertNoFeedingSchedule() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM feeding_schedules WHERE farm_id=?",
                Long.class, owner.farm())).isZero();
    }

    private JsonNode agentTurn(String channel, String prompt) throws Exception {
        return agentTurn(null, channel, prompt);
    }

    private String newConversation() throws Exception {
        return call(actor(post("/agent/conversations")), null, 201).path("id").asString();
    }

    private JsonNode agentTurn(String pinnedConversation, String channel, String prompt) throws Exception {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            String conversation = pinnedConversation == null ? newConversation() : pinnedConversation;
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
            System.out.printf("GEMINI_SMOKE backing off %ds before retry (same conversation=%s)%n",
                    delay, pinnedConversation != null);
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
        // Core's own sliding-window throttle (not the provider) can trip on setup calls; wait and retry.
        for (int attempt = 1; attempt <= MAX_ATTEMPTS && response.getResponse().getStatus() == 429
                && status != 429; attempt++) {
            String retryAfter = response.getResponse().getHeader("Retry-After");
            long delay = retryAfter != null && retryAfter.matches("[0-9]{1,3}")
                    ? Math.min(60, Long.parseLong(retryAfter)) : 20L * attempt;
            System.out.printf("GEMINI_SMOKE setup call throttled (429); waiting %ds%n", delay);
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
