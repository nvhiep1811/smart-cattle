package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.platform.farm.PlatformFarmAuditService;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformFarmAuditIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired EntityManager entities;
    @Autowired PlatformFarmAuditService service;

    private User actor(boolean admin) {
        String name = "audit_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private UUID farm(String state) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,? ,?)", id, "Audit fixture", state);
        return id;
    }

    private UUID audit(UUID farm, User actor, long version, String from, String to, String reason) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_status_audit_logs(id,farm_id,actor_id,from_status,to_status,from_version,to_version,reason)
                VALUES (?,?,?,?,?,?,?,?)
                """, id, farm, actor.getId(), from, to, version - 1, version, reason);
        return id;
    }

    @Test void listsOnlySelectedFarmHistoryInVersionOrderWithExplicitMetadata() throws Exception {
        User admin = actor(true);
        UUID id = farm("SUSPENDED");
        audit(id, admin, 1, "ACTIVE", "SUSPENDED", "First");
        audit(id, admin, 2, "SUSPENDED", "ACTIVE", "Second");
        UUID latest = audit(id, admin, 3, "ACTIVE", "SUSPENDED", "Third");
        audit(farm("SUSPENDED"), admin, 1, "ACTIVE", "SUSPENDED", "Other farm");
        String token = "Bearer " + tokens.generateToken(admin);
        mvc.perform(get("/admin/farms/{id}/status-history", id).param("size", "2").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0]", aMapWithSize(9)))
                .andExpect(jsonPath("$.data.items[0].id").value(latest.toString()))
                .andExpect(jsonPath("$.data.items[0].farmId").value(id.toString()))
                .andExpect(jsonPath("$.data.items[0].actorId").value(admin.getId().toString()))
                .andExpect(jsonPath("$.data.items[0].fromStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.items[0].toStatus").value("SUSPENDED"))
                .andExpect(jsonPath("$.data.items[0].fromVersion").value(2))
                .andExpect(jsonPath("$.data.items[0].toVersion").value(3))
                .andExpect(jsonPath("$.data.items[0].reason").value("Third"))
                .andExpect(jsonPath("$.data.items[0].createdAt").exists())
                .andExpect(jsonPath("$.data.items[1].toVersion").value(2))
                .andExpect(jsonPath("$.data.page.totalElements").value(3))
                .andExpect(jsonPath("$.data.page.totalPages").value(2));
        mvc.perform(get("/admin/farms/{id}/status-history", id).param("size", "2").param("page", "1")
                        .header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].toVersion").value(1));
    }

    @Test void existingFarmWithoutHistoryReturnsEmptyPageAndMissingFarmReturns404() throws Exception {
        String token = "Bearer " + tokens.generateToken(actor(true));
        mvc.perform(get("/admin/farms/{id}/status-history", farm("CLOSED")).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.page.totalElements").value(0))
                .andExpect(jsonPath("$.data.page.totalPages").value(0))
                .andExpect(jsonPath("$.data.page.page").value(0))
                .andExpect(jsonPath("$.data.page.size").value(20));
        mvc.perform(get("/admin/farms/{id}/status-history", UUID.randomUUID()).header("Authorization", token))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FARM_NOT_FOUND"));
    }

    @Test void paginationIsBoundedAndLargeOffsetsDoNotOverflow() throws Exception {
        String token = "Bearer " + tokens.generateToken(actor(true));
        UUID id = farm("ACTIVE");
        for (String[] input : new String[][]{{"size", "0"}, {"size", "51"}, {"page", "-1"}, {"page", "abc"}}) {
            mvc.perform(get("/admin/farms/{id}/status-history", id).param(input[0], input[1]).header("Authorization", token))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        mvc.perform(get("/admin/farms/{id}/status-history", id).param("page", "2147483647").param("size", "50")
                        .header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0));
        mvc.perform(get("/admin/farms/{id}/status-history", "invalid").header("Authorization", token))
                .andExpect(status().isBadRequest());
    }

    @Test void anonymousAndFarmMembersCannotReadAuditReasons() throws Exception {
        UUID id = farm("ACTIVE");
        mvc.perform(get("/admin/farms/{id}/status-history", id)).andExpect(status().isUnauthorized());
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            User member = actor(false);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                    UUID.randomUUID(), id, member.getId(), role);
            mvc.perform(get("/admin/farms/{id}/status-history", id)
                            .header("Authorization", "Bearer " + tokens.generateToken(member)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test void revokedAdminTokenCannotReadHistory() throws Exception {
        User admin = actor(true);
        String token = "Bearer " + tokens.generateToken(admin);
        UUID id = farm("ACTIVE");
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
        entities.clear();
        mvc.perform(get("/admin/farms/{id}/status-history", id).header("Authorization", token))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "FIELD_WORKER")
    void serviceRejectsFarmRoleBeforeReadingHistory() {
        assertThatThrownBy(() -> service.list(UUID.randomUUID(), 0, 20)).isInstanceOf(AccessDeniedException.class);
    }
}
