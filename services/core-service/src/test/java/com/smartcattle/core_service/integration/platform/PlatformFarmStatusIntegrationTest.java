package com.smartcattle.core_service.integration.platform;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformFarmStatusIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired EntityManager entities;

    private User actor(boolean admin) {
        String name = "status_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private UUID farm(String state) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,?)", id, "Status fixture", state);
        return id;
    }

    private ResultActions change(UUID id, String token, String target, long version, String reason) throws Exception {
        return mvc.perform(patch("/admin/farms/{id}/status", id).header("Authorization", token)
                .contentType("application/json").content(json.writeValueAsString(
                        Map.of("status", target, "expectedVersion", version, "reason", reason))));
    }

    @Test void statusAndAuditAdvanceTogetherWithoutChangingOwnerCoverage() throws Exception {
        UUID id = farm("ACTIVE");
        User owner = actor(false);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), id, owner.getId());
        UUID term = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,
                                             policy_snapshot,policy_revision)
                SELECT ?,?,plan_id,cows,0,CURRENT_TIMESTAMP,policy,revision FROM owner_free_offer
                """, term, owner.getId());
        var coverage = jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE id=?", term);
        User admin = actor(true);
        String token = "Bearer " + tokens.generateToken(admin);
        change(id, token, "SUSPENDED", 0, "  Review requested  ")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.data.version").value(1));
        assertThat(jdbc.queryForMap("SELECT actor_id,from_status,to_status,reason,from_version,to_version "
                        + "FROM farm_status_audit_logs WHERE farm_id=?", id))
                .containsEntry("actor_id", admin.getId()).containsEntry("from_status", "ACTIVE")
                .containsEntry("to_status", "SUSPENDED").containsEntry("reason", "Review requested")
                .containsEntry("from_version", 0L).containsEntry("to_version", 1L);
        change(id, token, "ACTIVE", 1, "Review resolved").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_status_audit_logs WHERE farm_id=? AND created_at IS NOT NULL",
                Integer.class, id)).isEqualTo(2);
        assertThat(jdbc.queryForMap("SELECT * FROM owner_plan_terms WHERE id=?", term)).isEqualTo(coverage);
    }

    @Test void rejectsStaleVersionAndRepeatedTransitionWithoutAdditionalAudit() throws Exception {
        UUID id = farm("ACTIVE");
        String token = "Bearer " + tokens.generateToken(actor(true));
        change(id, token, "SUSPENDED", 0, "Suspend").andExpect(status().isOk());
        change(id, token, "ACTIVE", 0, "Stale").andExpect(status().isConflict());
        change(id, token, "SUSPENDED", 1, "Already suspended").andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_status_audit_logs WHERE farm_id=?", Integer.class, id)).isEqualTo(1);
    }

    @Test void rejectsClosedTransitionsInvalidInputAndMissingFarm() throws Exception {
        String token = "Bearer " + tokens.generateToken(actor(true));
        UUID id = farm("ACTIVE");
        change(id, token, "CLOSED", 0, "Close").andExpect(status().isBadRequest());
        change(farm("CLOSED"), token, "ACTIVE", 0, "Reopen").andExpect(status().isConflict());
        change(id, token, "SUSPENDED", -1, "Reason").andExpect(status().isBadRequest());
        change(id, token, "SUSPENDED", 0, "  ").andExpect(status().isBadRequest());
        change(id, token, "SUSPENDED", 0, "x".repeat(501)).andExpect(status().isBadRequest());
        change(UUID.randomUUID(), token, "SUSPENDED", 0, "Reason")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FARM_NOT_FOUND"));
    }

    @Test void oldMemberTokensAreBlockedWhileSuspendedAndWorkAfterResume() throws Exception {
        UUID id = farm("ACTIVE");
        String admin = "Bearer " + tokens.generateToken(actor(true));
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            User member = actor(false);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                    UUID.randomUUID(), id, member.getId(), role);
            String token = "Bearer " + tokens.generateToken(member);
            long version = jdbc.queryForObject("SELECT version FROM farms WHERE id=?", Long.class, id);
            mvc.perform(get("/farms/{id}", id).header("Authorization", token)).andExpect(status().isOk());
            change(id, admin, "SUSPENDED", version, "Suspend").andExpect(status().isOk());
            entities.clear();
            mvc.perform(get("/farms/{id}", id).header("Authorization", token)).andExpect(status().isForbidden());
            mvc.perform(patch("/farms/{id}", id).header("Authorization", token).contentType("application/json")
                    .content("{\"name\":\"Forbidden rename\"}")).andExpect(status().isForbidden());
            change(id, admin, "ACTIVE", version + 1, "Resume").andExpect(status().isOk());
            entities.clear();
            mvc.perform(get("/farms/{id}", id).header("Authorization", token)).andExpect(status().isOk());
        }
    }

    @Test void onlyCurrentPlatformAdminCanChangeStatus() throws Exception {
        UUID id = farm("ACTIVE");
        mvc.perform(patch("/admin/farms/{id}/status", id).contentType("application/json")
                .content("{\"status\":\"SUSPENDED\",\"expectedVersion\":0,\"reason\":\"Reason\"}"))
                .andExpect(status().isUnauthorized());
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            User member = actor(false);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                    UUID.randomUUID(), id, member.getId(), role);
            change(id, "Bearer " + tokens.generateToken(member), "SUSPENDED", 0, "Reason")
                    .andExpect(status().isForbidden());
        }
        User admin = actor(true);
        String token = "Bearer " + tokens.generateToken(admin);
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
        entities.clear();
        change(id, token, "SUSPENDED", 0, "Reason").andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT status FROM farms WHERE id=?", String.class, id)).isEqualTo("ACTIVE");
    }
}
