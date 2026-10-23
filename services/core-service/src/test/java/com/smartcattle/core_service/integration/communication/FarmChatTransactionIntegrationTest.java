package com.smartcattle.core_service.integration.communication;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class FarmChatTransactionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;

    private final List<User> fixtureUsers = new ArrayList<>();
    private final String clientIp = "farm_chat_transaction_" + UUID.randomUUID();

    private UUID farm;
    private UUID ownerMembership;
    private UUID workerMembership;
    private User owner;
    private User worker;
    private String ownerToken;
    private String workerToken;

    @BeforeEach
    void setup() {
        owner = user("owner", "Transaction Owner");
        worker = user("worker", "Transaction Worker");
        ownerToken = bearer(owner);
        workerToken = bearer(worker);
        farm = UUID.randomUUID();
        ownerMembership = UUID.randomUUID();
        workerMembership = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", farm, "Farm chat transaction fixture");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FARM_OWNER','ACTIVE')", ownerMembership, farm, owner.getId());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')", workerMembership, farm, worker.getId());
    }

    @AfterEach
    void cleanup() {
        if (farm != null && tableExists("farm_chat_conversations")) {
            jdbc.update("DELETE FROM farm_chat_messages WHERE conversation_id IN "
                    + "(SELECT id FROM farm_chat_conversations WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM farm_chat_members WHERE conversation_id IN "
                    + "(SELECT id FROM farm_chat_conversations WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM farm_chat_conversations WHERE farm_id=?", farm);
        }
        if (farm != null) jdbc.update("DELETE FROM cattle_command_receipts WHERE farm_id=?", farm);
        if (farm != null) jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
        if (farm != null) jdbc.update("DELETE FROM farms WHERE id=?", farm);
        for (int index = fixtureUsers.size() - 1; index >= 0; index--) {
            users.deleteById(fixtureUsers.get(index).getId());
        }
    }

    @Test
    void createAndMessageRetriesReplayTheSameResourcesAndRejectChangedPayloads() throws Exception {
        String createBody = createBody("Hello");
        MvcResult created = mvc.perform(createRequest("create-replay", createBody))
                .andExpect(status().isCreated())
                .andReturn();
        UUID conversation = dataId(created);
        JsonNode createdData = responseData(created);

        MvcResult replayedCreate = mvc.perform(createRequest("create-replay", createBody("  Hello  ")))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(responseData(replayedCreate)).isEqualTo(createdData);
        mvc.perform(createRequest("create-replay", createBody("Changed")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        MvcResult sent = mvc.perform(sendRequest(conversation, "send-replay", "Worker reply"))
                .andExpect(status().isCreated())
                .andReturn();
        MvcResult replayedMessage = mvc.perform(sendRequest(conversation, "send-replay", "  Worker reply  "))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(responseData(replayedMessage)).isEqualTo(responseData(sent));
        mvc.perform(sendRequest(conversation, "send-replay", "Changed reply"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_conversations WHERE farm_id=?",
                Long.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_members WHERE conversation_id=?",
                Long.class, conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_messages WHERE conversation_id=?",
                Long.class, conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT last_sequence FROM farm_chat_conversations WHERE id=?",
                Long.class, conversation)).isEqualTo(2);
    }

    @Test
    void differentKeysCannotCreateADuplicateDirectPairOrOrphanReceipt() throws Exception {
        MvcResult first = mvc.perform(createRequest("direct-first", createBody(null)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID conversation = dataId(first);

        mvc.perform(createRequest("direct-second", createBody(null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_conversations WHERE farm_id=?",
                Long.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_members WHERE conversation_id=?",
                Long.class, conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                        + "WHERE farm_id=? AND user_id=? AND route='/farm-chat/conversations'",
                Long.class, farm, owner.getId())).isEqualTo(1);
    }

    @Test
    void concurrentDirectCreatesProduceOneConversationAndOneConflict() throws Exception {
        MockHttpServletRequestBuilder firstRequest = createRequest("direct-race-a", createBody(null));
        MockHttpServletRequestBuilder secondRequest = createRequest("direct-race-b", createBody(null));
        List<MvcResult> results = runTogether(firstRequest, secondRequest);

        assertThat(results).hasSize(2);
        assertThat(results.stream().map(result -> result.getResponse().getStatus()).toList())
                .containsExactlyInAnyOrder(201, 409);
        MvcResult winningResult = results.stream()
                .filter(result -> result.getResponse().getStatus() == 201)
                .findFirst()
                .orElseThrow();
        UUID conversation = dataId(winningResult);
        String winningKey = results.get(0) == winningResult ? "direct-race-a" : "direct-race-b";

        mvc.perform(createRequest(winningKey, createBody(null)))
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_conversations WHERE farm_id=?",
                Long.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_members WHERE conversation_id=?",
                Long.class, conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                        + "WHERE farm_id=? AND user_id=? AND route='/farm-chat/conversations'",
                Long.class, farm, owner.getId())).isEqualTo(1);
    }

    @Test
    void concurrentMessagesUseContiguousSequencesAndReplaySafely() throws Exception {
        MvcResult created = mvc.perform(createRequest("message-race-create", createBody("Initial")))
                .andExpect(status().isCreated())
                .andReturn();
        UUID conversation = dataId(created);

        List<MvcResult> results = runTogether(
                sendRequest(conversation, "message-race-worker", "Worker race"),
                sendRequestAsOwner(conversation, "message-race-owner", "Owner race"));

        assertThat(results.stream().map(result -> result.getResponse().getStatus()).toList())
                .containsOnly(201);
        assertThat(results.stream().map(this::sequence).toList()).containsExactlyInAnyOrder(2L, 3L);
        assertThat(jdbc.queryForObject("SELECT last_sequence FROM farm_chat_conversations WHERE id=?",
                Long.class, conversation)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_messages WHERE conversation_id=?",
                Long.class, conversation)).isEqualTo(3);

        long workerSequence = jdbc.queryForObject(
                "SELECT sequence FROM farm_chat_messages "
                        + "WHERE conversation_id=? AND sender_membership_id=? AND command_key=?",
                Long.class, conversation, workerMembership, "message-race-worker");

        mvc.perform(sendRequest(conversation, "message-race-worker", "  Worker race  "))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.sequence").value(workerSequence));
        mvc.perform(sendRequest(conversation, "message-race-worker", "Changed worker race"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    void failedInitialMessageRollsBackConversationMembersAndReceipt() throws Exception {
        String constraint = "ck_farm_chat_rollback_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.update("ALTER TABLE farm_chat_messages ADD CONSTRAINT " + constraint
                + " CHECK (content <> 'forced-rollback')");
        try {
            mvc.perform(createRequest("rollback-create", createBody("forced-rollback")))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONFLICT"));
        } finally {
            jdbc.update("ALTER TABLE farm_chat_messages DROP CONSTRAINT IF EXISTS " + constraint);
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_conversations WHERE farm_id=?",
                Long.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_members WHERE conversation_id IN "
                        + "(SELECT id FROM farm_chat_conversations WHERE farm_id=?)", Long.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_chat_messages WHERE conversation_id IN "
                        + "(SELECT id FROM farm_chat_conversations WHERE farm_id=?)", Long.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                        + "WHERE farm_id=? AND user_id=? AND route='/farm-chat/conversations'",
                Long.class, farm, owner.getId())).isZero();
    }

    private User user(String suffix, String displayName) {
        String username = "farm_chat_tx_" + suffix + "_" + UUID.randomUUID();
        User created = users.saveAndFlush(User.builder()
                .username(username)
                .email(username + "@example.test")
                .password("unused-test-hash")
                .displayName(displayName)
                .build());
        fixtureUsers.add(created);
        return created;
    }

    private String bearer(User user) {
        return "Bearer " + tokens.generateToken(user);
    }

    private String createBody(String initialMessage) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("conversationType", "DIRECT");
        body.put("title", null);
        body.put("memberMembershipIds", List.of(workerMembership));
        if (initialMessage != null) body.put("initialMessage", initialMessage);
        return json.writeValueAsString(body);
    }

    private MockHttpServletRequestBuilder createRequest(String key, String body) {
        return authenticated(post("/farm-chat/conversations"), ownerToken)
                .header("X-Farm-Id", farm)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder sendRequest(UUID conversation, String key, String content) throws Exception {
        return authenticated(post("/farm-chat/conversations/{id}/messages", conversation), workerToken)
                .header("X-Farm-Id", farm)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("content", content)));
    }

    private MockHttpServletRequestBuilder sendRequestAsOwner(UUID conversation, String key, String content)
            throws Exception {
        return authenticated(post("/farm-chat/conversations/{id}/messages", conversation), ownerToken)
                .header("X-Farm-Id", farm)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("content", content)));
    }

    private long sequence(MvcResult result) {
        try {
            return json.readTree(result.getResponse().getContentAsString()).path("data").path("sequence").asLong();
        } catch (Exception exception) {
            throw new AssertionError("Cannot read sequence from response", exception);
        }
    }

    private List<MvcResult> runTogether(MockHttpServletRequestBuilder firstRequest,
            MockHttpServletRequestBuilder secondRequest) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Future<MvcResult> first = executor.submit(gated(firstRequest, ready, start));
        Future<MvcResult> second = executor.submit(gated(secondRequest, ready, start));
        try {
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    private Callable<MvcResult> gated(MockHttpServletRequestBuilder request,
            CountDownLatch ready, CountDownLatch start) {
        return () -> {
            ready.countDown();
            if (!start.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent test did not receive its start signal");
            }
            return mvc.perform(request).andReturn();
        };
    }

    private MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", token)
                .with(servletRequest -> {
                    servletRequest.setRemoteAddr(clientIp);
                    return servletRequest;
                });
    }

    private JsonNode responseData(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString()).path("data");
    }

    private UUID dataId(MvcResult result) throws Exception {
        return UUID.fromString(responseData(result).path("id").asText());
    }

    private boolean tableExists(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM information_schema.tables "
                        + "WHERE table_schema=current_schema() AND table_name=?)",
                Boolean.class, table));
    }
}
