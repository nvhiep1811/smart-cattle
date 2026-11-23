package com.smartcattle.core_service.integration.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SupportTicketWorkflowIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired EntityManager entities;
    private UUID farm;
    private UUID ticket;
    private User creator;
    private User admin;
    private final String ip = "test_support_workflow_" + UUID.randomUUID();

    private User actor(boolean isAdmin) {
        String name = "workflow_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(isAdmin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    @BeforeEach void setup() {
        farm = UUID.randomUUID();
        ticket = UUID.randomUUID();
        creator = actor(false);
        admin = actor(true);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, "Workflow fixture");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), farm, creator.getId());
        jdbc.update("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES (?,?,?,'Test','Help','OTHER','NORMAL')",
                ticket, farm, creator.getId());
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, User user) {
        return request.header("Authorization", "Bearer " + tokens.generateToken(user))
                .with(r -> { r.setRemoteAddr(ip); return r; });
    }

    private ResultActions reply(User user, boolean adminRoute, String key, String content) throws Exception {
        return mvc.perform(auth(post((adminRoute ? "/admin" : "") + "/support-tickets/{id}/messages", ticket), user)
                .header("X-Farm-Id", farm).header("Idempotency-Key", key).contentType("application/json")
                .content(json.writeValueAsString(Map.of("content", content))));
    }

    private ResultActions transition(String target, long version) throws Exception {
        return mvc.perform(auth(patch("/admin/support-tickets/{id}/status", ticket), admin).contentType("application/json")
                .content(json.writeValueAsString(Map.of("status", target, "expectedVersion", version))));
    }

    @Test void creatorAndAdminExchangeRepliesWithoutChangingStatus() throws Exception {
        reply(creator, false, "member1", "  Cần hỗ trợ  ").andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.senderUserId").value(creator.getId().toString()))
                .andExpect(jsonPath("$.data.content").value("Cần hỗ trợ"));
        reply(admin, true, "admin1", "Đã tiếp nhận").andExpect(status().isCreated());
        mvc.perform(auth(get("/support-tickets/{id}/messages", ticket), creator).header("X-Farm-Id", farm).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(2))
                .andExpect(jsonPath("$.data.items.length()").value(1));
        mvc.perform(auth(get("/admin/support-tickets/{id}/messages", ticket), admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(2));
        assertThat(jdbc.queryForMap("SELECT status,version FROM support_tickets WHERE id=?", ticket))
                .containsEntry("status", "OPEN").containsEntry("version", 2L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=? AND action='REPLY'", Long.class, ticket)).isEqualTo(2);
    }

    @Test void otherOwnerCannotReadOrReplyAndMemberCannotUseAdminEndpoints() throws Exception {
        User owner = actor(false);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        reply(owner, false, "private", "Not mine").andExpect(status().isNotFound());
        mvc.perform(auth(get("/support-tickets/{id}/messages", ticket), owner).header("X-Farm-Id", farm))
                .andExpect(status().isNotFound());
        reply(creator, true, "bypass", "Admin bypass").andExpect(status().isForbidden());
        mvc.perform(auth(patch("/admin/support-tickets/{id}/status", ticket), creator).contentType("application/json")
                .content("{\"status\":\"IN_PROGRESS\",\"expectedVersion\":0}")).andExpect(status().isForbidden());
        mvc.perform(get("/support-tickets/{id}/messages", ticket)).andExpect(status().isUnauthorized());
    }

    @Test void sameReplyKeyReplaysAndChangedContentConflicts() throws Exception {
        String first = reply(creator, false, "repeat", "same").andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String second = reply(creator, false, "repeat", " same ").andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(second).path("data")).isEqualTo(json.readTree(first).path("data"));
        reply(creator, false, "repeat", "different").andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, ticket)).isEqualTo(1);
        reply(admin, true, "repeat", "other actor").andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket)).isEqualTo(2);
    }

    @Test void lifecycleAllowsResolutionReopenAndFinalCloseOnly() throws Exception {
        transition("RESOLVED", 0).andExpect(status().isConflict());
        transition("IN_PROGRESS", 0).andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1));
        transition("RESOLVED", 0).andExpect(status().isConflict());
        transition("RESOLVED", 1).andExpect(status().isOk());
        reply(creator, false, "resolved", "Vẫn bị lỗi").andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT status FROM support_tickets WHERE id=?", String.class, ticket)).isEqualTo("RESOLVED");
        transition("IN_PROGRESS", 2).andExpect(status().isOk());
        transition("RESOLVED", 3).andExpect(status().isOk());
        transition("CLOSED", 4).andExpect(status().isOk());
        transition("IN_PROGRESS", 5).andExpect(status().isConflict());
        reply(creator, false, "new", "After close").andExpect(status().isConflict());
        reply(admin, true, "new", "After close").andExpect(status().isConflict());
        reply(creator, false, "resolved", "Vẫn bị lỗi").andExpect(status().isConflict());
        mvc.perform(auth(get("/support-tickets/{id}/messages", ticket), creator).header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
    }

    @Test void memberReplyToResolvedTicketMustNotDisappearFromAdminWorkflow() throws Exception {
        transition("IN_PROGRESS", 0).andExpect(status().isOk());
        transition("RESOLVED", 1).andExpect(status().isOk());

        reply(creator, false, "still-broken", "Vẫn bị lỗi")
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_messages WHERE ticket_id=?", Long.class, ticket))
                .isZero();
        assertThat(jdbc.queryForMap("SELECT status,version FROM support_tickets WHERE id=?", ticket))
                .containsEntry("status", "RESOLVED").containsEntry("version", 2L);
    }

    @Test void creatorCanAcceptResolvedTicketButCannotAcceptBeforeResolution() throws Exception {
        mvc.perform(auth(post("/support-tickets/{id}/accept", ticket), creator).header("X-Farm-Id", farm)
                .contentType("application/json").content("{\"expectedVersion\":0}"))
                .andExpect(status().isConflict());
        transition("IN_PROGRESS", 0).andExpect(status().isOk());
        transition("RESOLVED", 1).andExpect(status().isOk());

        mvc.perform(auth(post("/support-tickets/{id}/accept", ticket), creator).header("X-Farm-Id", farm)
                .contentType("application/json").content("{\"expectedVersion\":2}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.version").value(3));
        reply(creator, false, "after-accept", "Still broken").andExpect(status().isConflict());
    }

    @Test void creatorCanReopenResolvedTicketWithReasonVisibleAsMessage() throws Exception {
        transition("IN_PROGRESS", 0).andExpect(status().isOk());
        transition("RESOLVED", 1).andExpect(status().isOk());

        mvc.perform(auth(post("/support-tickets/{id}/reopen", ticket), creator).header("X-Farm-Id", farm)
                .contentType("application/json").content("{\"expectedVersion\":2,\"reason\":\"Issue persists\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.data.version").value(3));
        assertThat(jdbc.queryForObject("SELECT content FROM support_ticket_messages WHERE ticket_id=?", String.class, ticket))
                .isEqualTo("Issue persists");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=? AND to_version=3", Long.class, ticket))
                .isEqualTo(1);
    }

    @Test void ticketDecisionRejectsOtherMemberStaleVersionAndBlankReason() throws Exception {
        User other = actor(false);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, other.getId());
        transition("IN_PROGRESS", 0).andExpect(status().isOk());
        transition("RESOLVED", 1).andExpect(status().isOk());

        mvc.perform(auth(post("/support-tickets/{id}/accept", ticket), other).header("X-Farm-Id", farm)
                .contentType("application/json").content("{\"expectedVersion\":2}"))
                .andExpect(status().isNotFound());
        mvc.perform(auth(post("/support-tickets/{id}/reopen", ticket), other).header("X-Farm-Id", farm)
                .contentType("application/json").content("{\"expectedVersion\":2,\"reason\":\"Still broken\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(auth(post("/support-tickets/{id}/accept", ticket), creator).header("X-Farm-Id", farm)
                .contentType("application/json").content("{\"expectedVersion\":1}"))
                .andExpect(status().isConflict());
        mvc.perform(auth(post("/support-tickets/{id}/reopen", ticket), creator).header("X-Farm-Id", farm)
                .contentType("application/json").content("{\"expectedVersion\":2,\"reason\":\"   \"}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForMap("SELECT status,version FROM support_tickets WHERE id=?", ticket))
                .containsEntry("status", "RESOLVED").containsEntry("version", 2L);
    }

    @Test void adminInboxPromotesMemberReplyAndIdentifiesLastSender() throws Exception {
        UUID newerTicket = UUID.randomUUID();
        jdbc.update("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) "
                + "VALUES (?,?,?,'Newer','Help','OTHER','NORMAL')", newerTicket, farm, creator.getId());
        jdbc.update("UPDATE support_tickets SET created_at=now()-interval '2 days',updated_at=now()-interval '2 days' WHERE id=?", ticket);
        jdbc.update("UPDATE support_tickets SET created_at=now()-interval '1 day',updated_at=now()-interval '1 day' WHERE id=?", newerTicket);

        reply(creator, false, "follow-up", "Please check again").andExpect(status().isCreated());
        mvc.perform(auth(get("/admin/support-tickets"), admin).param("farmId", farm.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(ticket.toString()))
                .andExpect(jsonPath("$.data.items[0].lastMessageBy").value("MEMBER"))
                .andExpect(jsonPath("$.data.items[0].lastMessageAt").exists());
    }

    @Test void assignmentRequiresActiveAdminAndVersionButDoesNotRestrictOtherAdmins() throws Exception {
        User assignee = actor(true);
        mvc.perform(auth(patch("/admin/support-tickets/{id}/assignment", ticket), admin).contentType("application/json")
                .content(json.writeValueAsString(Map.of("assignedAdminId", assignee.getId(), "expectedVersion", 0))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.assignedAdminId").value(assignee.getId().toString()));
        transition("IN_PROGRESS", 1).andExpect(status().isOk());
        for (UUID invalid : new UUID[]{creator.getId(), UUID.randomUUID()}) {
            mvc.perform(auth(patch("/admin/support-tickets/{id}/assignment", ticket), admin).contentType("application/json")
                    .content(json.writeValueAsString(Map.of("assignedAdminId", invalid, "expectedVersion", 2))))
                    .andExpect(status().isBadRequest());
        }
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", assignee.getId());
        entities.clear();
        mvc.perform(auth(patch("/admin/support-tickets/{id}/assignment", ticket), admin).contentType("application/json")
                .content(json.writeValueAsString(Map.of("assignedAdminId", assignee.getId(), "expectedVersion", 2))))
                .andExpect(status().isBadRequest());
    }

    @Test void invalidMessagesFiltersAndVersionAreRejected() throws Exception {
        for (String content : new String[]{" ", "x".repeat(10001), "a\u0000b"}) {
            reply(creator, false, UUID.randomUUID().toString(), content).andExpect(status().isBadRequest());
        }
        reply(creator, false, " ", "valid").andExpect(status().isBadRequest());
        transition("BOGUS", 0).andExpect(status().isBadRequest());
        transition("IN_PROGRESS", -1).andExpect(status().isBadRequest());
        mvc.perform(auth(get("/support-tickets/{id}/messages", ticket), creator).header("X-Farm-Id", farm).param("size", "51"))
                .andExpect(status().isBadRequest());
        mvc.perform(auth(get("/support-tickets/{id}/messages", ticket), creator)).andExpect(status().isBadRequest());
    }

    @Test void farmIsolationAndRevocationStillApplyToMessages() throws Exception {
        UUID otherFarm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", otherFarm, "Other");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), otherFarm, creator.getId());
        mvc.perform(auth(get("/support-tickets/{id}/messages", ticket), creator).header("X-Farm-Id", otherFarm))
                .andExpect(status().isNotFound());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?", farm);
        entities.clear();
        reply(creator, false, "revoked", "No longer allowed").andExpect(status().isForbidden());
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        entities.clear();
        reply(admin, true, "support", "Admin still supports").andExpect(status().isCreated());
    }
}
