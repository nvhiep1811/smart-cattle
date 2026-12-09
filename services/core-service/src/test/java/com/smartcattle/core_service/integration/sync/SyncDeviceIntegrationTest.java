package com.smartcattle.core_service.integration.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SyncDeviceIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    private JsonNode owner() throws Exception {
        String name = "sync_" + UUID.randomUUID().toString().replace("-", "");
        return json.readTree(mvc.perform(post("/test/farms")
                .with(r -> { r.setRemoteAddr(name); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                        "username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", "Sync test"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
    }
    private String farm(JsonNode u) { return u.path("user").path("memberships").get(0).path("farmId").asText(); }
    private String token(JsonNode u) { return "Bearer " + u.path("token").asText(); }
    private String body(UUID installation) { return "{\"installationId\":\"" + installation + "\",\"platform\":\"ANDROID\",\"appVersion\":\"1.0\"}"; }
    private JsonNode register(JsonNode u, String farm, UUID installation) throws Exception {
        return json.readTree(mvc.perform(post("/sync/devices").header("Authorization", token(u))
                .header("X-Farm-Id", farm).contentType("application/json").content(body(installation)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    @Test void registrationReplaysAndRevocationIsTerminalAndIdempotent() throws Exception {
        var u = owner(); var installation = UUID.randomUUID();
        var first = register(u, farm(u), installation);
        assertThat(register(u, farm(u), installation).path("id").asText()).isEqualTo(first.path("id").asText());
        String route = "/sync/devices/" + first.path("id").asText() + "/revoke";
        for (int i = 0; i < 2; i++) mvc.perform(post(route).header("Authorization", token(u)).header("X-Farm-Id", farm(u)))
                .andExpect(status().isOk());
        mvc.perform(post("/sync/devices").header("Authorization", token(u)).header("X-Farm-Id", farm(u))
                .contentType("application/json").content(body(installation))).andExpect(status().isConflict());
    }

    @Test void workerOwnsSeparateDeviceAndCannotRevokeOwnersDevice() throws Exception {
        var a = owner(); var b = owner();
        jdbc.update("""
                INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status)
                VALUES (?,?,?,'FIELD_WORKER','ACTIVE')
                """, UUID.randomUUID(), UUID.fromString(farm(a)), UUID.fromString(b.at("/user/id").asText()));
        em.clear(); var installation = UUID.randomUUID();
        var first = register(a, farm(a), installation); var second = register(b, farm(a), installation);
        assertThat(second.path("id").asText()).isNotEqualTo(first.path("id").asText());
        mvc.perform(post("/sync/devices/" + first.path("id").asText() + "/revoke")
                .header("Authorization", token(b)).header("X-Farm-Id", farm(a))).andExpect(status().isForbidden());
    }

    @Test void rejectsCrossTenantDisabledMembershipAndPlatformAdmin() throws Exception {
        var a = owner(); var b = owner();
        mvc.perform(post("/sync/devices").header("Authorization", token(a)).header("X-Farm-Id", farm(b))
                .contentType("application/json").content(body(UUID.randomUUID()))).andExpect(status().isForbidden());
        jdbc.update("update farm_memberships set status='DISABLED' where farm_id=?", UUID.fromString(farm(a))); em.clear();
        mvc.perform(post("/sync/devices").header("Authorization", token(a)).header("X-Farm-Id", farm(a))
                .contentType("application/json").content(body(UUID.randomUUID()))).andExpect(status().isForbidden());
        jdbc.update("update users set platform_role='SUPER_ADMIN' where id=?", UUID.fromString(b.path("user").path("id").asText())); em.clear();
        mvc.perform(post("/sync/devices").header("Authorization", token(b)).header("X-Farm-Id", farm(b))
                .contentType("application/json").content(body(UUID.randomUUID()))).andExpect(status().isForbidden());
    }

    @Test void rejectsInvalidInputMissingFarmAndUnauthenticatedRequest() throws Exception {
        var u = owner();
        for (String payload : new String[]{"{}", body(UUID.randomUUID()).replace("ANDROID", "WEB"), body(UUID.randomUUID()).replace("1.0", "   ")})
            mvc.perform(post("/sync/devices").header("Authorization", token(u)).header("X-Farm-Id", farm(u))
                    .contentType("application/json").content(payload)).andExpect(status().isBadRequest());
        mvc.perform(post("/sync/devices").header("Authorization", token(u)).contentType("application/json")
                .content(body(UUID.randomUUID()))).andExpect(status().isBadRequest());
        mvc.perform(post("/sync/devices").contentType("application/json").content(body(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
    }
}
