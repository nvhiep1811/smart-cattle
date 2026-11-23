package com.smartcattle.core_service.integration.auth;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ProfileIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    private final ObjectMapper json = new ObjectMapper();

    private User account() {
        String name = "profile_" + UUID.randomUUID().toString().replace("-", "");
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unchanged-hash").displayName("Original").enabled(true).build());
    }

    private String bearer(User user) { return "Bearer " + jwt.generateToken(user); }

    @Test void savesOwnUnicodeNameWithoutChangingIdentityOrSecurityState() throws Exception {
        User own = account();
        User other = account();
        String token = bearer(own);
        mvc.perform(patch("/auth/me").header("Authorization", token)
                        .contentType(APPLICATION_JSON).content("{\"displayName\":\"  Nguyễn Văn An  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("USER_PROFILE_UPDATED"))
                .andExpect(jsonPath("$.data.displayName").value("Nguyễn Văn An"))
                .andExpect(jsonPath("$.data.id").value(own.getId().toString()))
                .andExpect(jsonPath("$.data.password").doesNotExist());
        em.flush();
        em.clear();
        User stored = users.findById(own.getId()).orElseThrow();
        assertThat(stored.getDisplayName()).isEqualTo("Nguyễn Văn An");
        assertThat(stored.getUsername()).isEqualTo(own.getUsername());
        assertThat(stored.getEmail()).isEqualTo(own.getEmail());
        assertThat(stored.getPassword()).isEqualTo("unchanged-hash");
        assertThat(stored.getTokenVersion()).isZero();
        assertThat(stored.getPlatformRole()).isNull();
        assertThat(users.findById(other.getId()).orElseThrow().getDisplayName()).isEqualTo("Original");
        mvc.perform(get("/auth/me").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.displayName").value("Nguyễn Văn An"));
    }

    @Test void platformAdminCanUpdateOwnProfileWithoutFarmContext() throws Exception {
        User user = account();
        user.setPlatformRole(PlatformRole.SUPER_ADMIN);
        users.saveAndFlush(user);
        mvc.perform(patch("/auth/me").header("Authorization", bearer(user))
                        .contentType(APPLICATION_JSON).content("{\"displayName\":\"Administrator\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.platformRole").value("SUPER_ADMIN"));
    }

    @Test void rejectsInvalidNamesWithoutWriting() throws Exception {
        User user = account();
        String token = bearer(user);
        for (String body : new String[]{"{}", "{\"displayName\":null}",
                "{\"displayName\":\"   \"}", "{\"displayName\":123}",
                json.writeValueAsString(Map.of("displayName", "x".repeat(151))),
                json.writeValueAsString(Map.of("displayName", "name\nlog-forgery"))}) {
            mvc.perform(patch("/auth/me").header("Authorization", token)
                            .contentType(APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        em.flush();
        assertThat(jdbc.queryForObject("select display_name from users where id=?", String.class, user.getId()))
                .isEqualTo("Original");
    }

    @Test void savesLanguageChoiceOnItsOwnAndReturnsItOnMe() throws Exception {
        User user = account();
        String token = bearer(user);
        mvc.perform(get("/auth/me").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.locale").doesNotExist());
        mvc.perform(patch("/auth/me").header("Authorization", token)
                        .contentType(APPLICATION_JSON).content("{\"locale\":\"en\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.locale").value("en"))
                .andExpect(jsonPath("$.data.displayName").value("Original"));
        mvc.perform(patch("/auth/me").header("Authorization", token)
                        .contentType(APPLICATION_JSON).content("{\"displayName\":\"Somchai\",\"locale\":\"vi\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.locale").value("vi"))
                .andExpect(jsonPath("$.data.displayName").value("Somchai"));
        em.flush();
        assertThat(jdbc.queryForObject("select locale from users where id=?", String.class, user.getId()))
                .isEqualTo("vi");
    }

    @Test void rejectsLanguagesTheAppsDoNotShip() throws Exception {
        User user = account();
        String token = bearer(user);
        for (String body : new String[]{"{\"locale\":\"fr\"}", "{\"locale\":\"EN-us\"}", "{\"locale\":123}",
                "{\"locale\":null}", "{\"locale\":\"pseudo\"}"}) {
            mvc.perform(patch("/auth/me").header("Authorization", token)
                            .contentType(APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        em.flush();
        assertThat(jdbc.queryForObject("select locale from users where id=?", String.class, user.getId())).isNull();
    }

    @Test void rejectsMassAssignmentIncludingOtherAccountIds() throws Exception {
        User user = account();
        String token = bearer(user);
        for (String field : new String[]{"id", "username", "email", "password", "platformRole",
                "memberships", "enabled", "tokenVersion", "rowVersion", "unknown"}) {
            mvc.perform(patch("/auth/me").header("Authorization", token).contentType(APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("displayName", "Attacker", field, "forged"))))
                    .andExpect(status().isBadRequest());
        }
        em.flush();
        assertThat(jdbc.queryForObject("select display_name from users where id=?", String.class, user.getId()))
                .isEqualTo("Original");
    }

    @Test void rejectsAnonymousAndDisabledAccounts() throws Exception {
        mvc.perform(patch("/auth/me").contentType(APPLICATION_JSON).content("{\"displayName\":\"Name\"}"))
                .andExpect(status().isUnauthorized());
        User user = account();
        String token = bearer(user);
        user.setEnabled(false);
        users.saveAndFlush(user);
        em.clear();
        mvc.perform(patch("/auth/me").header("Authorization", token)
                        .contentType(APPLICATION_JSON).content("{\"displayName\":\"Name\"}"))
                .andExpect(status().isUnauthorized());
    }
}
