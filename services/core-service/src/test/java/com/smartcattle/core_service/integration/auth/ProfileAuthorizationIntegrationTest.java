package com.smartcattle.core_service.integration.auth;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.UpdateProfileRequest;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.auth.service.ProfileService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ProfileAuthorizationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired ProfileService profiles;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    private User account() {
        String name = "profile_grant_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused").displayName("Original").enabled(true).build());
    }

    @Test void ownerAndWorkerCanEditProfileWithoutSelectingFarmOrChangingMembership() throws Exception {
        UUID farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, "Profile scope test");
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            User user = account();
            UUID membership = UUID.randomUUID();
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,?,'ACTIVE')",
                    membership, farm, user.getId(), role);
            mvc.perform(patch("/auth/me").header("Authorization", "Bearer " + jwt.generateToken(user))
                            .contentType(APPLICATION_JSON).content("{\"displayName\":\"New name\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.memberships[0].role").value(role));
            assertThat(jdbc.queryForObject("SELECT farm_role FROM farm_memberships WHERE id=?", String.class, membership))
                    .isEqualTo(role);
        }
    }

    @Test void serviceRechecksDisabledStateInsteadOfTrustingCachedAuthenticationEntity() {
        User user = account();
        // Simulate a newer committed row versus the entity retained by an authentication caller.
        jdbc.update("UPDATE users SET enabled=FALSE,row_version=row_version+1 WHERE id=?", user.getId());
        assertThat(user.isEnabled()).isTrue();
        assertThatThrownBy(() -> profiles.update(user.getId(), new UpdateProfileRequest("Forged update")))
                .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
        assertThat(jdbc.queryForObject("SELECT display_name FROM users WHERE id=?", String.class, user.getId()))
                .isEqualTo("Original");
        em.clear();
    }
}
