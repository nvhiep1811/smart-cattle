package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformSupportAuditIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    private User actor(boolean admin) {
        String name = "support_audit_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private UUID ticket(User creator, UUID farm) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority)
                VALUES (?,?,?,'Private title','Private ticket body','TECHNICAL','NORMAL')
                """, id, farm, creator.getId());
        return id;
    }

    private UUID farm() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", id, "Support audit fixture");
        return id;
    }

    private UUID event(UUID ticket, UUID farm, User actor, String action, Long version) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO support_ticket_audit_logs
                    (id,ticket_id,farm_id,actor_id,action,from_version,to_version,detail,created_at)
                VALUES (?,?,?,?,?,?,?,'{"internal":"Private audit payload"}'::jsonb,'2026-01-01T00:00:00Z')
                """, id, ticket, farm, actor.getId(), action, version, version == null ? null : version + 1);
        return id;
    }

    @Test void exposesAllTicketActionsAsSixFieldMetadataOnly() throws Exception {
        User admin = actor(true);
        UUID farm = farm();
        UUID ticket = ticket(admin, farm);
        event(ticket, farm, admin, "CREATE", null);
        event(ticket, farm, admin, "REPLY", 0L);
        event(ticket, farm, admin, "ASSIGN", 1L);
        event(ticket, farm, admin, "CHANGE_STATUS", 2L);
        var result = mvc.perform(get("/admin/audit-logs").param("source", "SUPPORT_TICKET")
                        .param("targetId", ticket.toString()).param("actorId", admin.getId().toString())
                        .header("Authorization", "Bearer " + tokens.generateToken(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(4))
                .andExpect(jsonPath("$.data.items.length()").value(4));
        for (int i = 0; i < 4; i++) {
            result.andExpect(jsonPath("$.data.items[" + i + "]", aMapWithSize(6)))
                    .andExpect(jsonPath("$.data.items[" + i + "].source").value("SUPPORT_TICKET"))
                    .andExpect(jsonPath("$.data.items[" + i + "].targetId").value(ticket.toString()))
                    .andExpect(jsonPath("$.data.items[" + i + "].actorId").value(admin.getId().toString()))
                    .andExpect(jsonPath("$.data.items[" + i + "].createdAt").value("2026-01-01T00:00:00Z"));
        }
        result.andExpect(jsonPath("$.data.items[*].action", containsInAnyOrder(
                "CREATE", "REPLY", "ASSIGN", "CHANGE_STATUS")));
    }

    @Test void combinesSourceTargetAndActorFilters() throws Exception {
        User admin = actor(true);
        User other = actor(false);
        UUID farm = farm();
        UUID ticket = ticket(other, farm);
        UUID expected = event(ticket, farm, admin, "REPLY", 0L);
        event(ticket, farm, other, "CREATE", null);
        event(ticket(other, farm), farm, admin, "CREATE", null);
        String token = "Bearer " + tokens.generateToken(admin);
        mvc.perform(get("/admin/audit-logs").param("source", "SUPPORT_TICKET")
                        .param("targetId", ticket.toString()).param("actorId", admin.getId().toString())
                        .header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(expected.toString()))
                .andExpect(jsonPath("$.data.page.totalElements").value(1));
        mvc.perform(get("/admin/audit-logs").param("source", "SUPPORT_TICKET")
                        .param("targetId", UUID.randomUUID().toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
    }

    @Test void defaultListMergesThreeSourcesWithStablePagination() throws Exception {
        User admin = actor(true);
        UUID farm = farm();
        UUID support = event(ticket(admin, farm), farm, admin, "CREATE", null);
        UUID farmEvent = UUID.randomUUID();
        UUID planEvent = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_status_audit_logs
                    (id,farm_id,actor_id,from_status,to_status,from_version,to_version,reason,created_at)
                VALUES (?,?,?,'ACTIVE','SUSPENDED',0,1,'Private reason','2026-01-01T00:00:00Z')
                """, farmEvent, farm, admin.getId());
        jdbc.update("""
                INSERT INTO service_plan_audit_logs(id,plan_id,actor_id,action,detail,created_at)
                VALUES (?,'00000000-0000-0000-0000-000000000001',?,'CHANGE_STATUS','{}','2026-01-01T00:00:00Z')
                """, planEvent, admin.getId());
        UUID[] expected = {farmEvent, planEvent, support};
        String token = "Bearer " + tokens.generateToken(admin);
        for (int page = 0; page < 3; page++) {
            mvc.perform(get("/admin/audit-logs").param("actorId", admin.getId().toString())
                            .param("page", Integer.toString(page)).param("size", "1").header("Authorization", token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].id").value(expected[page].toString()))
                    .andExpect(jsonPath("$.data.page.totalElements").value(3));
        }
        mvc.perform(get("/admin/audit-logs").param("source", "").param("actorId", admin.getId().toString())
                        .param("page", "3").param("size", "1").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.page.totalElements").value(3));
    }

    @Test void ticketCreatorCannotReadPlatformAuditEvenWithOwnFarmHeader() throws Exception {
        UUID farm = farm();
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            User member = actor(false);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                    UUID.randomUUID(), farm, member.getId(), role);
            UUID ticket = ticket(member, farm);
            event(ticket, farm, member, "CREATE", null);
            mvc.perform(get("/admin/audit-logs").param("source", "SUPPORT_TICKET")
                            .param("targetId", ticket.toString()).header("X-Farm-Id", farm.toString())
                            .header("Authorization", "Bearer " + tokens.generateToken(member)))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/admin/audit-logs").param("source", "SUPPORT_TICKET"))
                .andExpect(status().isUnauthorized());
    }
}
