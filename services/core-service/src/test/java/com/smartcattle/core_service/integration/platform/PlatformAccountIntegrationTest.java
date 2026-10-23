package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformAccountIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired AuthService auth;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    private final ObjectMapper json = new ObjectMapper();

    private User account(boolean admin) {
        String name = "account_" + UUID.randomUUID().toString().replace("-", "");
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unchanged-hash").displayName("Account fixture")
                .platformRole(admin ? PlatformRole.SUPER_ADMIN : null).enabled(true).build());
    }

    private String bearer(User user) { return "Bearer " + jwt.generateToken(user); }

    private String command(boolean enabled, long version) {
        return json.writeValueAsString(Map.of("enabled", enabled, "expectedVersion", version,
                "reason", "Reviewed support request"));
    }

    @Test void adminSearchAndDetailReturnAccountMetadataOnly() throws Exception {
        User admin = account(true);
        User target = account(false);
        mvc.perform(get("/admin/users").param("query", target.getUsername())
                        .header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(target.getId().toString()))
                .andExpect(jsonPath("$.data.items[0].password").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].tokenVersion").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].memberships").doesNotExist());
        mvc.perform(get("/admin/users/{id}", target.getId()).header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.enabled").value(true));
    }

    @Test void disablingRevokesSessionsAndIsAuditedWithoutChangingFarmRoles() throws Exception {
        User admin = account(true);
        User target = account(false);
        String targetBearer = bearer(target);
        String refresh = auth.createRefreshToken(target).getToken();
        em.flush();
        mvc.perform(patch("/admin/users/{id}/status", target.getId()).header("Authorization", bearer(admin))
                        .contentType(APPLICATION_JSON).content(command(false, target.getRowVersion())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.version").value(1));
        em.clear();
        assertThat(users.findById(target.getId()).orElseThrow().getPlatformRole()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=? and not revoked",
                Integer.class, target.getId())).isZero();
        mvc.perform(get("/auth/me").header("Authorization", targetBearer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/refresh").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", refresh))))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/audit-logs").param("source", "USER_STATUS")
                        .param("targetId", target.getId().toString()).header("Authorization", bearer(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].actorId").value(admin.getId().toString()));
        mvc.perform(patch("/admin/users/{id}/status", target.getId()).header("Authorization", bearer(admin))
                        .contentType(APPLICATION_JSON).content(command(true, 1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.enabled").value(true));
        em.clear();
        mvc.perform(get("/auth/me").header("Authorization", targetBearer)).andExpect(status().isUnauthorized());
    }

    @Test void rejectsNonAdminMissingTargetInvalidInputSelfDisableAndStaleVersion() throws Exception {
        User admin = account(true);
        User ordinary = account(false);
        mvc.perform(get("/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/users").header("Authorization", bearer(ordinary)))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/admin/users/{id}/status", admin.getId()).header("Authorization", bearer(ordinary))
                        .contentType(APPLICATION_JSON).content(command(false, 0))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/users/{id}", UUID.randomUUID()).header("Authorization", bearer(admin)))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/admin/users/{id}/status", admin.getId()).header("Authorization", bearer(admin))
                        .contentType(APPLICATION_JSON).content(command(false, 0))).andExpect(status().isConflict());
        mvc.perform(patch("/admin/users/{id}/status", ordinary.getId()).header("Authorization", bearer(admin))
                        .contentType(APPLICATION_JSON).content(command(false, 99))).andExpect(status().isConflict());
        for (String body : new String[]{"{}", "{\"enabled\":\"false\",\"expectedVersion\":0,\"reason\":\"test\"}",
                "{\"enabled\":false,\"expectedVersion\":0,\"reason\":\" \"}",
                "{\"enabled\":false,\"expectedVersion\":0,\"reason\":\"test\",\"platformRole\":\"SUPER_ADMIN\"}"}) {
            mvc.perform(patch("/admin/users/{id}/status", ordinary.getId()).header("Authorization", bearer(admin))
                            .contentType(APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("select enabled from users where id=?", Boolean.class, ordinary.getId())).isTrue();
    }
}
