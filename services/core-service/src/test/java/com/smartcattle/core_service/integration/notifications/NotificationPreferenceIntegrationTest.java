package com.smartcattle.core_service.integration.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class NotificationPreferenceIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    private static final String URL = "/notifications/preferences";
    private static final String SETTINGS = """
        {"enabledTypes":["WORK","HEALTH"],"channels":["IN_APP"],
         "quietHoursEnabled":true,"quietHoursStart":"22:00:00","quietHoursEnd":"06:00:00","timeZone":"Asia/Ho_Chi_Minh"}
        """;

    private JsonNode owner() throws Exception {
        String name = "prefs_" + UUID.randomUUID().toString().replace("-", "");
        String body = json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                "password", "StrongPass!123", "farmName", "Preferences test"));
        return json.readTree(mvc.perform(post("/test/farms").with(r -> {r.setRemoteAddr(name); return r;})
                .contentType("application/json").content(body)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).path("data");
    }
    private String farm(JsonNode user) { return user.path("user").path("memberships").get(0).path("farmId").asText(); }
    private String bearer(JsonNode user) { return "Bearer " + user.path("token").asText(); }

    @Test void defaultsDoNotWriteAndReplacementPersistsWithoutDuplicateRows() throws Exception {
        var user = owner();
        int before = jdbc.queryForObject("select count(*) from notification_preferences", Integer.class);
        mvc.perform(get(URL).header("Authorization", bearer(user)).header("X-Farm-Id", farm(user)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.quietHoursEnabled").value(false));
        assertThat(jdbc.queryForObject("select count(*) from notification_preferences", Integer.class)).isEqualTo(before);
        for (int i = 0; i < 2; i++) mvc.perform(put(URL).header("Authorization", bearer(user))
                .header("X-Farm-Id", farm(user)).contentType("application/json").content(SETTINGS))
                .andExpect(status().isOk());
        mvc.perform(get(URL).header("Authorization", bearer(user)).header("X-Farm-Id", farm(user)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.enabledTypes[0]").value("HEALTH"))
                .andExpect(jsonPath("$.data.quietHoursStart").value("22:00:00"));
        assertThat(jdbc.queryForObject("select count(*) from notification_preferences", Integer.class)).isEqualTo(before + 1);
    }

    @Test void crossFarmAndDisabledMembershipCannotReadOrWrite() throws Exception {
        var a = owner(); var b = owner();
        mvc.perform(get(URL).header("Authorization", bearer(a)).header("X-Farm-Id", farm(b))).andExpect(status().isForbidden());
        mvc.perform(put(URL).header("Authorization", bearer(a)).header("X-Farm-Id", farm(b))
                .contentType("application/json").content(SETTINGS)).andExpect(status().isForbidden());
        jdbc.update("update farm_memberships set status='DISABLED' where farm_id=?", UUID.fromString(farm(a)));
        entityManager.clear();
        mvc.perform(get(URL).header("Authorization", bearer(a)).header("X-Farm-Id", farm(a))).andExpect(status().isForbidden());
    }

    @Test void workerPreferencesAreSeparateFromOwnerInSameFarm() throws Exception {
        var owner = owner(); var worker = owner();
        jdbc.update("""
                INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status)
                VALUES (?,?,?,'FIELD_WORKER','ACTIVE')
                """, UUID.randomUUID(), UUID.fromString(farm(owner)), UUID.fromString(worker.at("/user/id").asText()));
        entityManager.clear();
        mvc.perform(put(URL).header("Authorization", bearer(worker)).header("X-Farm-Id", farm(owner))
                .contentType("application/json").content(SETTINGS)).andExpect(status().isOk());
        mvc.perform(get(URL).header("Authorization", bearer(owner)).header("X-Farm-Id", farm(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.quietHoursEnabled").value(false));
        mvc.perform(get(URL).header("Authorization", bearer(worker)).header("X-Farm-Id", farm(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.quietHoursEnabled").value(true));
    }

    @Test void emptySelectionsCanDisableOptionalNotifications() throws Exception {
        var user = owner();
        String body = """
            {"enabledTypes":[],"channels":[],"quietHoursEnabled":false,"timeZone":"Asia/Ho_Chi_Minh"}
            """;
        mvc.perform(put(URL).header("Authorization", bearer(user)).header("X-Farm-Id", farm(user))
                .contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabledTypes").isEmpty()).andExpect(jsonPath("$.data.channels").isEmpty());
    }

    @Test void rejectsInvalidSettingsAndMissingFarm() throws Exception {
        var user = owner();
        mvc.perform(get(URL).header("Authorization", bearer(user))).andExpect(status().isBadRequest());
        for (String body : new String[]{"{}", SETTINGS.replace("Asia/Ho_Chi_Minh", "invalid/zone"),
                SETTINGS.replace("06:00:00", "22:00:00"), SETTINGS.replace("WORK", "UNKNOWN")}) {
            mvc.perform(put(URL).header("Authorization", bearer(user)).header("X-Farm-Id", farm(user))
                    .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
        mvc.perform(get(URL).header("X-Farm-Id", farm(user))).andExpect(status().isUnauthorized());
    }
}
