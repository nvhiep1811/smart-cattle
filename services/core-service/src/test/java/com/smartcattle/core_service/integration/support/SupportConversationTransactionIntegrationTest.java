package com.smartcattle.core_service.integration.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.support.service.SupportConversationAdminService;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SupportConversationTransactionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired EntityManager entities;
    @Autowired SupportConversationAdminService adminService;

    private UUID farm;
    private UUID conversation;
    private UUID membership;
    private User worker;
    private User admin;
    private String workerToken;
    private String adminToken;
    private final String clientIp = "support_conversation_tx_" + UUID.randomUUID();

    @BeforeEach void setup() {
        worker = user("worker", null);
        admin = user("admin", PlatformRole.SUPER_ADMIN);
        workerToken = bearer(worker);
        adminToken = bearer(admin);
        farm = UUID.randomUUID();
        membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", farm, "Support conversation transaction fixture");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                membership, farm, worker.getId());
    }

    @AfterEach void cleanup() {
        if (conversation != null) {
            jdbc.update("DELETE FROM support_messages WHERE conversation_id=?", conversation);
            jdbc.update("DELETE FROM support_conversations WHERE id=?", conversation);
        }
        if (farm != null) {
            jdbc.update("DELETE FROM cattle_command_receipts WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
        }
        if (admin != null) users.deleteById(admin.getId());
        if (worker != null) users.deleteById(worker.getId());
    }

    private User user(String suffix, PlatformRole role) {
        String username = "support_conversation_tx_" + suffix + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(username).email(username + "@example.test")
                .password("unused-test-hash").platformRole(role).build());
    }

    private String bearer(User user) {
        return "Bearer " + tokens.generateToken(user);
    }

    private MockHttpServletRequestBuilder request(String path, String token) {
        return post(path).header("Authorization", token)
                .with(r -> { r.setRemoteAddr(clientIp); return r; });
    }

    private UUID create() throws Exception {
        MvcResult result = mvc.perform(request("/support-conversations", workerToken)
                        .header("X-Farm-Id", farm).header("Idempotency-Key", "create")
                        .contentType("application/json").content("{\"content\":\"Initial message\"}"))
                .andExpect(status().isCreated()).andReturn();
        conversation = UUID.fromString(json.readTree(result.getResponse().getContentAsString()).path("data").path("id").asText());
        return conversation;
    }

    private MvcResult memberMessage(String key, String content) throws Exception {
        return mvc.perform(request("/support-conversations/" + conversation + "/messages", workerToken)
                        .header("X-Farm-Id", farm).header("Idempotency-Key", key)
                        .contentType("application/json").content("{\"content\":\"" + content + "\"}"))
                .andReturn();
    }

    private MvcResult adminMessage(String key, String content) throws Exception {
        return mvc.perform(request("/admin/support-conversations/" + conversation + "/messages", adminToken)
                        .header("Idempotency-Key", key).contentType("application/json")
                        .content("{\"content\":\"" + content + "\"}"))
                .andReturn();
    }

    private List<MvcResult> race(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var one = executor.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return first.call(); });
            var two = executor.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return second.call(); });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void concurrentRetryWithSameMemberKeyCreatesOneMessage() throws Exception {
        create();
        List<MvcResult> results = race(() -> memberMessage("same-key", "Same message"),
                () -> memberMessage("same-key", "Same message"));
        assertThat(results.stream().map(r -> r.getResponse().getStatus())).containsExactly(201, 201);
        JsonNode first = json.readTree(results.getFirst().getResponse().getContentAsString()).path("data");
        JsonNode second = json.readTree(results.getLast().getResponse().getContentAsString()).path("data");
        assertThat(second).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?", Long.class, conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT last_sequence FROM support_conversations WHERE id=?", Long.class, conversation)).isEqualTo(2);
    }

    @Test void concurrentMemberAndAdminMessagesUseContiguousSequences() throws Exception {
        create();
        List<MvcResult> results = race(() -> memberMessage("member-race", "Worker message"),
                () -> adminMessage("admin-race", "Admin message"));
        assertThat(results.stream().map(r -> r.getResponse().getStatus())).containsExactly(201, 201);
        List<Integer> sequences = new ArrayList<>();
        for (MvcResult result : results) {
            sequences.add(json.readTree(result.getResponse().getContentAsString()).path("data").path("sequence").asInt());
        }
        assertThat(sequences).containsExactlyInAnyOrder(2, 3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?", Long.class, conversation)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT last_sequence FROM support_conversations WHERE id=?", Long.class, conversation)).isEqualTo(3);
    }

    @Test void realMessageInsertConstraintFailureDoesNotAdvanceCounter() throws Exception {
        create();
        // Corrupt only this disposable fixture so the next real INSERT violates UNIQUE(conversation_id, sequence).
        jdbc.update("UPDATE support_conversations SET last_sequence=0 WHERE id=?", conversation);
        entities.clear();
        assertThat(memberMessage("constraint-failure", "This insert must fail").getResponse().getStatus()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?", Long.class, conversation)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_sequence FROM support_conversations WHERE id=?", Long.class, conversation)).isZero();
    }

    @Test void failedInitialMessageRollsBackConversationAndReceipt() throws Exception {
        String constraint = "support_conv_fail_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("ALTER TABLE support_messages ADD CONSTRAINT " + constraint
                + " CHECK (content <> 'force-create-constraint-failure')");
        try {
            MvcResult result = mvc.perform(request("/support-conversations", workerToken)
                            .header("X-Farm-Id", farm).header("Idempotency-Key", "create-failure")
                            .contentType("application/json")
                            .content("{\"content\":\"force-create-constraint-failure\"}"))
                    .andReturn();
            assertThat(result.getResponse().getStatus()).isEqualTo(409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM support_conversations WHERE farm_id=? AND opened_by=?",
                    Long.class, farm, worker.getId())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                            + "WHERE farm_id=? AND user_id=? AND route='/support-conversations' AND command_key=?",
                    Long.class, farm, worker.getId(), "create-failure")).isZero();
        } finally {
            jdbc.execute("ALTER TABLE support_messages DROP CONSTRAINT " + constraint);
        }
    }

    @Test
    @WithMockUser(roles = "FARM_OWNER")
    void directAdminServiceCallsCannotBypassAdminBoundary() {
        assertThatThrownBy(() -> adminService.get(UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
    }
}
