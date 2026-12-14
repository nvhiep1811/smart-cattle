package com.smartcattle.core_service.integration.auth;

import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthService;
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
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** "Phiên đăng nhập" end to end: V266 columns, own-sessions-only list, revoke one, revoke the others. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccountSessionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired AuthService auth;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    private final ObjectMapper json = new ObjectMapper();

    private User account() {
        String name = "session_" + UUID.randomUUID().toString().replace("-", "");
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unchanged-hash").displayName("Session fixture").enabled(true).build());
    }

    private AuthResponse signIn(User user) {
        AuthResponse response = auth.createAuthResponse(user, true);
        em.flush();
        return response;
    }

    private UUID latestFamily(User user) {
        return jdbc.queryForObject("""
                select family_id from refresh_tokens where user_id=? and not revoked
                order by created_at desc limit 1""", UUID.class, user.getId());
    }

    @Test void listsOnlyMySessionsAndMarksTheCurrentOne() throws Exception {
        User me = account();
        signIn(me);
        AuthResponse phone = signIn(me);
        signIn(account()); // someone else's session never shows up

        mvc.perform(get("/auth/sessions").header("Authorization", "Bearer " + phone.getToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SESSION_LIST_SUCCESS"))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.current == true)]", hasSize(1)))
                .andExpect(jsonPath("$.data[0].signedInAt").exists())
                .andExpect(jsonPath("$.data[0].token").doesNotExist());
    }

    @Test void signingOutAnotherDeviceEndsItsAccessAndRefreshAtOnce() throws Exception {
        User me = account();
        AuthResponse laptop = signIn(me);
        UUID laptopFamily = latestFamily(me);
        AuthResponse phone = signIn(me);

        mvc.perform(delete("/auth/sessions/{id}", laptopFamily).header("Authorization", "Bearer " + phone.getToken()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SESSION_REVOKE_SUCCESS"));
        em.clear();

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + laptop.getToken()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/refresh").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", laptop.getRefreshToken()))))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + phone.getToken()))
                .andExpect(status().isOk());
    }

    @Test void anotherAccountsSessionOrAnUnknownIdIsNotFound() throws Exception {
        User me = account();
        AuthResponse mine = signIn(me);
        User other = account();
        signIn(other);
        UUID othersFamily = latestFamily(other);

        mvc.perform(delete("/auth/sessions/{id}", othersFamily).header("Authorization", "Bearer " + mine.getToken()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
        mvc.perform(delete("/auth/sessions/{id}", UUID.randomUUID()).header("Authorization", "Bearer " + mine.getToken()))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=? and not revoked",
                Integer.class, other.getId())).isEqualTo(1);
        mvc.perform(get("/auth/sessions")).andExpect(status().isUnauthorized());
    }

    @Test void signingOutOtherDevicesKeepsThisOne() throws Exception {
        User me = account();
        AuthResponse first = signIn(me);
        signIn(me);
        AuthResponse here = signIn(me);

        mvc.perform(post("/auth/sessions/revoke-others").header("Authorization", "Bearer " + here.getToken()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revoked").value(2));
        em.clear();

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + here.getToken())).andExpect(status().isOk());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + first.getToken()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/sessions").header("Authorization", "Bearer " + here.getToken()))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].current").value(true));
    }
}
