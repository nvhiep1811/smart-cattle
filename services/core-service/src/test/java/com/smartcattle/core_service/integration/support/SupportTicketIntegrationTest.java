package com.smartcattle.core_service.integration.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.email.support-to=support@example.test",
        "app.email.public-web-origin=https://smartcattle.test"})
@AutoConfigureMockMvc
@Transactional
class SupportTicketIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired EntityManager entities;
    private final String clientIp = "2001:db8::" + UUID.randomUUID().toString().substring(0, 4);

    private User actor(boolean admin) {
        String name = "support_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private UUID farm() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", id, "Support test");
        return id;
    }

    private User member(UUID farm, String role) {
        User user = actor(false);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                UUID.randomUUID(), farm, user.getId(), role);
        return user;
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, User user) {
        return request.header("Authorization", "Bearer " + tokens.generateToken(user))
                .with(r -> { r.setRemoteAddr(clientIp); return r; });
    }

    private String body(String title) throws Exception {
        return json.writeValueAsString(Map.of("title", title, "content", "  Không xem được thông báo.  ",
                "category", "TECHNICAL", "priority", "NORMAL"));
    }

    private MockHttpServletRequestBuilder createRequest(UUID farm, User user, String key, String body) {
        return auth(post("/support-tickets"), user).header("X-Farm-Id", farm)
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private UUID create(UUID farm, User user) throws Exception {
        MvcResult result = mvc.perform(createRequest(farm, user, UUID.randomUUID().toString(), body("Lỗi thông báo")))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(json.readTree(result.getResponse().getContentAsString()).path("data").path("id").asText());
    }

    @Test void creatorIdentityAndInitialStateAreServerControlled() throws Exception {
        UUID farm = farm();
        User worker = member(farm, "FIELD_WORKER");
        jdbc.update("""
                INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance)
                    SELECT id,lower(btrim(email)),'WORKER_EMAIL' FROM users WHERE id=?
                """, worker.getId());
        String request = body("  Lỗi thông báo  ").replace("}", ",\"createdBy\":\"" + UUID.randomUUID()
                + "\",\"status\":\"CLOSED\",\"assignedAdminId\":\"" + UUID.randomUUID() + "\"}");
        MvcResult result = mvc.perform(createRequest(farm, worker, UUID.randomUUID().toString(), request))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.title").value("Lỗi thông báo"))
                .andExpect(jsonPath("$.data.content").value("Không xem được thông báo."))
                .andExpect(jsonPath("$.data.farmId").value(farm.toString()))
                .andExpect(jsonPath("$.data.createdBy").value(worker.getId().toString()))
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.assignedAdminId").isEmpty())
                .andExpect(jsonPath("$.data.version").value(0)).andReturn();
        UUID id = UUID.fromString(json.readTree(result.getResponse().getContentAsString()).path("data").path("id").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",
                Long.class, "support-ticket:" + id + ":%")).isEqualTo(2);
        String queued = jdbc.queryForObject("SELECT plain_variables::text FROM email_outbox WHERE idempotency_key=?",
                String.class, "support-ticket:" + id + ":receipt");
        assertThat(queued).doesNotContain("Không xem được thông báo", "Private body");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=? AND actor_id=? AND farm_id=? AND action='CREATE'",
                Long.class, id, worker.getId(), farm)).isEqualTo(1);
        mvc.perform(auth(get("/support-tickets/{id}", id), worker).header("X-Farm-Id", farm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(id.toString()));
    }

    @Test void sameFarmOwnerAndOtherWorkersCannotReadCreatorsTicket() throws Exception {
        UUID farm = farm();
        User creator = member(farm, "FIELD_WORKER");
        UUID id = create(farm, creator);
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            User other = member(farm, role);
            mvc.perform(auth(get("/support-tickets/{id}", id), other).header("X-Farm-Id", farm))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SUPPORT_TICKET_NOT_FOUND"));
            mvc.perform(auth(get("/support-tickets"), other).header("X-Farm-Id", farm))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
        }
        mvc.perform(auth(get("/support-tickets/{id}", UUID.randomUUID()), creator).header("X-Farm-Id", farm))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SUPPORT_TICKET_NOT_FOUND"));
    }

    @Test void listIsPaginatedAndDoesNotIncludePrivateBody() throws Exception {
        UUID farm = farm();
        User owner = member(farm, "FARM_OWNER");
        create(farm, owner);
        create(farm, owner);
        mvc.perform(auth(get("/support-tickets"), owner).header("X-Farm-Id", farm).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].content").doesNotExist())
                .andExpect(jsonPath("$.data.page.totalElements").value(2))
                .andExpect(jsonPath("$.data.page.totalPages").value(2));
        mvc.perform(auth(get("/support-tickets"), owner).header("X-Farm-Id", farm).param("status", "CLOSED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
        mvc.perform(auth(get("/support-tickets"), owner).header("X-Farm-Id", farm).param("page", "2147483647"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.page.totalElements").value(2));
    }

    @Test void crossFarmAccessAndSpoofedFarmAreRejected() throws Exception {
        UUID farm = farm();
        UUID otherFarm = farm();
        User creator = member(farm, "FIELD_WORKER");
        UUID id = create(farm, creator);
        mvc.perform(auth(get("/support-tickets/{id}", id), creator).header("X-Farm-Id", otherFarm))
                .andExpect(status().isForbidden());
        mvc.perform(createRequest(otherFarm, creator, "other", body("Other"))).andExpect(status().isForbidden());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), otherFarm, creator.getId());
        entities.clear();
        mvc.perform(auth(get("/support-tickets/{id}", id), creator).header("X-Farm-Id", otherFarm))
                .andExpect(status().isNotFound());
    }

    @Test void retryDoesNotDuplicateTicketOrAudit() throws Exception {
        UUID farm = farm();
        User creator = member(farm, "FIELD_WORKER");
        String key = UUID.randomUUID().toString();
        String payload = body("Repeat");
        String first = mvc.perform(createRequest(farm, creator, key, payload)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = mvc.perform(createRequest(farm, creator, key, payload)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(second).path("data")).isEqualTo(json.readTree(first).path("data"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_tickets WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
        mvc.perform(createRequest(farm, creator, key, body("Changed"))).andExpect(status().isConflict());
    }

    @Test void adminReadsSupportAcrossFarmStatesButMembersCannotUseAdminApi() throws Exception {
        UUID farm = farm();
        User creator = member(farm, "FIELD_WORKER");
        UUID id = create(farm, creator);
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        entities.clear();
        User admin = actor(true);
        mvc.perform(auth(get("/admin/support-tickets/{id}", id), admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.createdBy").value(creator.getId().toString()))
                .andExpect(jsonPath("$.data.content").exists()).andExpect(jsonPath("$.data.cattle").doesNotExist());
        mvc.perform(auth(get("/admin/support-tickets"), admin).param("farmId", farm.toString()).param("status", "OPEN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].content").doesNotExist());
        mvc.perform(auth(get("/admin/support-tickets/{id}", id), creator)).andExpect(status().isForbidden());
        mvc.perform(auth(get("/admin/support-tickets"), creator)).andExpect(status().isForbidden());
        mvc.perform(auth(get("/admin/support-tickets/{id}", UUID.randomUUID()), admin)).andExpect(status().isNotFound());
        mvc.perform(createRequest(farm, admin, "admin", body("Not a member"))).andExpect(status().isForbidden());
    }

    @Test void revokedMembershipAndSuspendedFarmBlockEvenCreator() throws Exception {
        UUID farm = farm();
        User creator = member(farm, "FIELD_WORKER");
        UUID id = create(farm, creator);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?", farm);
        entities.clear();
        mvc.perform(auth(get("/support-tickets/{id}", id), creator).header("X-Farm-Id", farm)).andExpect(status().isForbidden());
        mvc.perform(createRequest(farm, creator, "disabled", body("Disabled"))).andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE farm_id=?", farm);
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        entities.clear();
        mvc.perform(auth(get("/support-tickets"), creator).header("X-Farm-Id", farm)).andExpect(status().isForbidden());
        mvc.perform(createRequest(farm, creator, "suspended", body("Suspended"))).andExpect(status().isForbidden());
    }

    @Test void missingCredentialsAndRevokedAdminAreRejected() throws Exception {
        mvc.perform(get("/support-tickets")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/support-tickets")).andExpect(status().isUnauthorized());
        mvc.perform(post("/support-tickets").contentType(MediaType.APPLICATION_JSON).content(body("Anonymous")))
                .andExpect(status().isUnauthorized());
        User admin = actor(true);
        String token = tokens.generateToken(admin);
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
        entities.clear();
        mvc.perform(get("/admin/support-tickets").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    @Test void invalidBodyTenantAndPageHaveControlledErrors() throws Exception {
        UUID farm = farm();
        User creator = member(farm, "FIELD_WORKER");
        for (String title : new String[]{"  ", "x".repeat(201)}) {
            mvc.perform(createRequest(farm, creator, UUID.randomUUID().toString(), body(title))).andExpect(status().isBadRequest());
        }
        for (String payload : new String[]{"{}", body("Valid").replace("TECHNICAL", "INVALID"),
                body("Valid").replace("NORMAL", "INVALID"), body("Valid").replace("Không xem được thông báo.", "x".repeat(10001))}) {
            mvc.perform(createRequest(farm, creator, UUID.randomUUID().toString(), payload)).andExpect(status().isBadRequest());
        }
        mvc.perform(auth(post("/support-tickets"), creator).header("X-Farm-Id", farm)
                .contentType(MediaType.APPLICATION_JSON).content(body("Missing key"))).andExpect(status().isBadRequest());
        mvc.perform(auth(get("/support-tickets"), creator)).andExpect(status().isBadRequest());
        for (String[] parameter : new String[][]{{"page", "-1"}, {"size", "0"}, {"size", "51"}, {"status", "INVALID"}}) {
            mvc.perform(auth(get("/support-tickets"), creator).header("X-Farm-Id", farm).param(parameter[0], parameter[1]))
                    .andExpect(status().isBadRequest());
        }
    }
}
