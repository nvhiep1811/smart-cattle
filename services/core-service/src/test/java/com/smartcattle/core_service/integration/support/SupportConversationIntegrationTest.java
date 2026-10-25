package com.smartcattle.core_service.integration.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import jakarta.persistence.EntityManager;
import java.util.UUID;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SupportConversationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired EntityManager entities;

    private UUID farm;
    private UUID conversation;
    private UUID membership;
    private User worker;
    private User owner;
    private User admin;
    private String workerToken;
    private String ownerToken;
    private String adminToken;
    private final String clientIp = "support_conversation_" + UUID.randomUUID();

    private User user(String suffix, PlatformRole role) {
        String username = "support_conversation_" + suffix + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(username).email(username + "@example.test")
                .password("unused-test-hash").platformRole(role).build());
    }

    @BeforeEach void setup() {
        worker = user("worker", null);
        owner = user("owner", null);
        admin = user("admin", PlatformRole.SUPER_ADMIN);
        workerToken = bearer(worker);
        ownerToken = bearer(owner);
        adminToken = bearer(admin);
        farm = UUID.randomUUID();
        membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", farm, "Support conversation fixture");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                membership, farm, worker.getId());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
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
        if (owner != null) users.deleteById(owner.getId());
        if (worker != null) users.deleteById(worker.getId());
    }

    private String bearer(User user) {
        return "Bearer " + tokens.generateToken(user);
    }

    private MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", token)
                .with(r -> { r.setRemoteAddr(clientIp); return r; });
    }

    private MockHttpServletRequestBuilder createRequest(String token, String key, String content) {
        return authenticated(post("/support-conversations"), token)
                .header("X-Farm-Id", farm)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"" + content + "\"}");
    }

    private UUID create(String key, String content) throws Exception {
        MvcResult result = mvc.perform(createRequest(workerToken, key, content))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode data = json.readTree(result.getResponse().getContentAsString()).path("data");
        conversation = UUID.fromString(data.path("id").asText());
        return conversation;
    }

    private MvcResult sendMember(String key, String content) throws Exception {
        return mvc.perform(authenticated(post("/support-conversations/{id}/messages", conversation), workerToken)
                .header("X-Farm-Id", farm).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"" + content + "\"}"))
                .andReturn();
    }

    @Test void creationStoresInitialMessageAndServerControlledIdentity() throws Exception {
        UUID id = create("create-1", "  Cần hỗ trợ đăng nhập  ");
        mvc.perform(authenticated(get("/support-conversations/{id}", id), workerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id.toString()))
                .andExpect(jsonPath("$.data.farmId").value(farm.toString()))
                .andExpect(jsonPath("$.data.openedBy").value(worker.getId().toString()))
                .andExpect(jsonPath("$.data.messageCount").value(1));
        mvc.perform(authenticated(get("/support-conversations/{id}/messages", id), workerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].senderUserId").value(worker.getId().toString()))
                .andExpect(jsonPath("$.data.items[0].content").value("Cần hỗ trợ đăng nhập"))
                .andExpect(jsonPath("$.data.items[0].sequence").value(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_conversations WHERE id=?", Long.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_sequence FROM support_conversations WHERE id=?", Long.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?", Long.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND user_id=? AND route='/support-conversations'",
                Long.class, farm, worker.getId())).isEqualTo(1);
    }

    @Test void ownerAndOtherMemberCannotReadWorkersConversationButAdminCan() throws Exception {
        UUID id = create("privacy-1", "Nội dung riêng tư");
        User otherWorker = user("other", null);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), farm, otherWorker.getId());
        String otherToken = bearer(otherWorker);
        try {
            for (String token : new String[]{ownerToken, otherToken}) {
                mvc.perform(authenticated(get("/support-conversations/{id}", id), token).header("X-Farm-Id", farm))
                        .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SUPPORT_CONVERSATION_NOT_FOUND"));
                mvc.perform(authenticated(get("/support-conversations/{id}/messages", id), token).header("X-Farm-Id", farm))
                        .andExpect(status().isNotFound());
            }
            mvc.perform(authenticated(get("/support-conversations"), ownerToken).header("X-Farm-Id", farm))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
            mvc.perform(authenticated(get("/admin/support-conversations"), adminToken)
                            .param("farmId", farm.toString()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1));
            mvc.perform(authenticated(get("/admin/support-conversations/{id}", id), adminToken))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.openedBy").value(worker.getId().toString()));
            mvc.perform(authenticated(get("/admin/support-conversations/{id}/messages", id), adminToken))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1));
        } finally {
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=? AND user_id=?", farm, otherWorker.getId());
            users.deleteById(otherWorker.getId());
        }
    }

    @Test void memberAndAdminMessagesAreOrderedAndUseSeparateBoundaries() throws Exception {
        UUID id = create("message-1", "Tin đầu tiên");
        sendMember("message-2", "Tin của worker");
        mvc.perform(authenticated(post("/admin/support-conversations/{id}/messages", id), adminToken)
                        .header("Idempotency-Key", "message-3").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Phản hồi từ hỗ trợ\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.senderUserId").value(admin.getId().toString()))
                .andExpect(jsonPath("$.data.sequence").value(3));
        mvc.perform(authenticated(get("/support-conversations/{id}/messages", id), workerToken)
                        .header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(3))
                .andExpect(jsonPath("$.data.items[0].sequence").value(1))
                .andExpect(jsonPath("$.data.items[2].sequence").value(3));
        mvc.perform(authenticated(post("/admin/support-conversations/{id}/messages", id), workerToken)
                        .header("Idempotency-Key", "bypass").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Không được phép\"}"))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT last_sequence FROM support_conversations WHERE id=?", Long.class, id)).isEqualTo(3);
    }

    @Test void idempotencyReplaysNormalizedContentAndRejectsChangedContent() throws Exception {
        create("repeat-create", "Nội dung");
        String first = mvc.perform(createRequest(workerToken, "repeat-create", "Nội dung"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String second = mvc.perform(createRequest(workerToken, "repeat-create", "  Nội dung  "))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(second).path("data")).isEqualTo(json.readTree(first).path("data"));
        mvc.perform(createRequest(workerToken, "repeat-create", "Nội dung khác"))
                .andExpect(status().isConflict());
        String message = sendMember("repeat-message", "Tin nhắn").getResponse().getContentAsString();
        String replay = sendMember("repeat-message", "  Tin nhắn  ").getResponse().getContentAsString();
        assertThat(json.readTree(replay).path("data")).isEqualTo(json.readTree(message).path("data"));
        sendMember("repeat-message", "Nội dung khác");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?", Long.class, conversation)).isEqualTo(2);
    }

    @Test void invalidInputsPaginationAndMissingAuthenticationAreControlled() throws Exception {
        mvc.perform(post("/support-conversations").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"anonymous\"}"))
                .andExpect(status().isUnauthorized());
        for (String payload : new String[]{"{}", "{\"content\":\" \"}", "{\"content\":\"" + "x".repeat(10001) + "\"}"}) {
            mvc.perform(authenticated(post("/support-conversations"), workerToken).header("X-Farm-Id", farm)
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(authenticated(post("/support-conversations"), workerToken).header("X-Farm-Id", farm)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Missing key\"}"))
                .andExpect(status().isBadRequest());
        create("pagination", "Valid");
        for (String[] parameter : new String[][]{{"page", "-1"}, {"size", "0"}, {"size", "51"}}) {
            mvc.perform(authenticated(get("/support-conversations"), workerToken).header("X-Farm-Id", farm)
                            .param(parameter[0], parameter[1]))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(authenticated(get("/support-conversations/{id}/messages", conversation), workerToken)
                        .header("X-Farm-Id", farm).param("page", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test void revokedMembershipAndWrongTenantBlockAllMemberOperations() throws Exception {
        UUID id = create("scope-1", "Scoped");
        UUID otherFarm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", otherFarm, "Other farm");
        try {
            mvc.perform(authenticated(get("/support-conversations/{id}", id), workerToken).header("X-Farm-Id", otherFarm))
                    .andExpect(status().isForbidden());
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership);
            entities.clear();
            mvc.perform(authenticated(get("/support-conversations"), workerToken).header("X-Farm-Id", farm))
                    .andExpect(status().isForbidden());
            assertThat(sendMember("revoked", "Không gửi được").getResponse().getStatus()).isEqualTo(403);
        } finally {
            jdbc.update("DELETE FROM farms WHERE id=?", otherFarm);
        }
    }

    @Test void revokedAdminCannotReadOrSend() throws Exception {
        UUID id = create("admin-revoke", "Admin access");
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
        entities.clear();
        mvc.perform(authenticated(get("/admin/support-conversations/{id}", id), adminToken))
                .andExpect(status().isForbidden());
        mvc.perform(authenticated(post("/admin/support-conversations/{id}/messages", id), adminToken)
                        .header("Idempotency-Key", "revoked-admin").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Denied\"}"))
                .andExpect(status().isForbidden());
    }
}
