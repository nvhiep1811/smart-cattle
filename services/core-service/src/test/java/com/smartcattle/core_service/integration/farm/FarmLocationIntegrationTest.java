package com.smartcattle.core_service.integration.farm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.platform.activity.UserActivityRecorder;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import jakarta.persistence.EntityManager;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.farm-creation.enabled=true", "app.account-onboarding.enabled=true"})
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmLocationIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc, @Autowired UserActivityRecorder activity) {
        try {
            activity.flush();
        } finally {
            SCHEMA.drop(jdbc);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entities;

    private JsonNode onboard(String province) throws Exception {
        return onboardWithCountry(null, province);
    }

    private JsonNode onboardWithCountry(String country, String province) throws Exception {
        String name = "geo_" + UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> body = new HashMap<>(Map.of("username", name, "email", name + "@example.test",
                "password", "StrongPass!123", "farmName", "Geo farm"));
        if (country != null) body.put("countryCode", country);
        if (province != null) body.put("provinceCode", province);
        String response = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data");
    }

    private UUID farmId(JsonNode auth) {
        return UUID.fromString(auth.path("user").path("memberships").get(0).path("farmId").asText());
    }

    @Test void oldOnboardingPayloadDefaultsToVietnamWithUnknownProvince() throws Exception {
        JsonNode auth = onboard(null);
        UUID farm = farmId(auth);
        assertThat(jdbc.queryForObject("SELECT province_code FROM farms WHERE id=?", String.class, farm)).isNull();
        mvc.perform(get("/farms/{id}", farm).header("Authorization", "Bearer " + auth.path("token").asText()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.provinceCode").value((String) null))
                .andExpect(jsonPath("$.data.countryCode").value("VN"));
    }

    @Test void foreignCountryWithoutProvinceIsAcceptedButVietnamProvinceIsRejected() throws Exception {
        JsonNode auth = onboardWithCountry("TH", null);
        UUID farm = farmId(auth);
        mvc.perform(get("/farms/{id}", farm).header("Authorization", "Bearer " + auth.path("token").asText()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.countryCode").value("TH"));

        String name = "invalid_geo_" + UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> body = Map.of("username", name, "email", name + "@example.test",
                "password", "StrongPass!123", "farmName", "Invalid location", "countryCode", "TH", "provinceCode", "15",
                "acceptedTerms", true);
        mvc.perform(post("/onboarding/farms").with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class, name)).isZero();
    }

    @Test void ownerCanSwitchCountryAndLegacyProvinceUpdatePromotesCountry() throws Exception {
        JsonNode auth = onboard(null);
        UUID farm = farmId(auth);
        String bearer = "Bearer " + auth.path("token").asText();
        mvc.perform(patch("/farms/{id}/location", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"countryCode\":\"TH\",\"provinceCode\":null}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.countryCode").value("TH"));
        mvc.perform(patch("/farms/{id}/location", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"provinceCode\":\"15\"}"))
                .andExpect(status().isBadRequest());
        jdbc.update("UPDATE farms SET country_code=NULL WHERE id=?", farm);
        entities.clear();
        mvc.perform(patch("/farms/{id}/location", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"provinceCode\":\"15\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.countryCode").value("VN"));
    }

    @Test void ownerCanUpdateFarmDetailsWithoutOverwritingOmittedFieldsAndCanClearAddress() throws Exception {
        JsonNode auth = onboard(null);
        UUID farm = farmId(auth);
        String bearer = "Bearer " + auth.path("token").asText();

        mvc.perform(patch("/farms/{id}", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"address\":\"  12 Farm Road  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Geo farm"))
                .andExpect(jsonPath("$.data.address").value("12 Farm Road"));

        mvc.perform(patch("/farms/{id}", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"name\":\"Updated farm\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Updated farm"))
                .andExpect(jsonPath("$.data.address").value("12 Farm Road"));

        mvc.perform(patch("/farms/{id}", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"address\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Updated farm"))
                .andExpect(jsonPath("$.data.address").value((String) null));

        mvc.perform(patch("/farms/{id}", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"address\":\"Temporary address\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.address").value("Temporary address"));
        mvc.perform(patch("/farms/{id}", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"address\":\"  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Updated farm"))
                .andExpect(jsonPath("$.data.address").value((String) null));
    }

    @Test void workerCannotUpdateFarmAddress() throws Exception {
        JsonNode auth = onboard(null);
        UUID farm = farmId(auth);
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=?", farm);
        entities.clear();

        mvc.perform(patch("/farms/{id}", farm)
                        .header("Authorization", "Bearer " + auth.path("token").asText())
                        .contentType("application/json").content("{\"address\":\"Worker edit\"}"))
                .andExpect(status().isForbidden());
    }

    @Test void farmDetailsPatchRejectsEmptyUnknownAndMalformedFields() throws Exception {
        JsonNode auth = onboard(null);
        UUID farm = farmId(auth);
        String bearer = "Bearer " + auth.path("token").asText();
        String longName = "{\"name\":\"" + "n".repeat(151) + "\"}";
        String longAddress = "{\"address\":\"" + "a".repeat(501) + "\"}";
        for (String body : new String[]{"{}", "{\"unknown\":\"value\"}", "{\"name\":\"  \"}",
                "{\"address\":12}", longName, longAddress}) {
            mvc.perform(patch("/farms/{id}", farm).header("Authorization", bearer)
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test void rejectsNullCountryUnknownPatchFieldAndUnknownCountry() throws Exception {
        JsonNode auth = onboard(null);
        UUID farm = farmId(auth);
        String bearer = "Bearer " + auth.path("token").asText();
        for (String body : new String[]{"{\"countryCode\":null}", "{\"unknown\":\"TH\"}",
                "{\"countryCode\":\"ZZ\"}"}) {
            mvc.perform(patch("/farms/{id}/location", farm).header("Authorization", bearer)
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test void databaseRejectsForeignCountryWithVietnameseProvince() throws Exception {
        JsonNode auth = onboardWithCountry("TH", null);
        assertThatThrownBy(() -> jdbc.update("UPDATE farms SET province_code='15' WHERE id=?", farmId(auth)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void databaseRejectsMissingCountryWithVietnameseProvince() throws Exception {
        JsonNode auth = onboard("15");
        assertThatThrownBy(() -> jdbc.update("UPDATE farms SET country_code=NULL WHERE id=?", farmId(auth)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void knownProvinceIsSavedAndUnknownCodeCannotCreateIdentity() throws Exception {
        JsonNode auth = onboard("15");
        assertThat(jdbc.queryForObject("SELECT province_code FROM farms WHERE id=?", String.class, farmId(auth)))
                .isEqualTo("15");
        String name = "bad_geo_" + UUID.randomUUID().toString().replace("-", "");
        int membershipsBefore = jdbc.queryForObject("SELECT count(*) FROM farm_memberships", Integer.class);
        int termsBefore = jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms", Integer.class);
        String payload = json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                "password", "StrongPass!123", "farmName", "Bad geo", "provinceCode", "99",
                "acceptedTerms", true));
        mvc.perform(post("/onboarding/farms").with(request -> { request.setRemoteAddr(name); return request; })
                .contentType("application/json").content(payload))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE username=?", Integer.class, name)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farms WHERE name='Bad geo'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships", Integer.class))
                .isEqualTo(membershipsBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms", Integer.class))
                .isEqualTo(termsBefore);
    }

    @Test void onlyOwnerCanSetOrClearOwnLocation() throws Exception {
        JsonNode owner = onboard(null);
        JsonNode other = onboard(null);
        UUID farm = farmId(owner);
        String bearer = "Bearer " + owner.path("token").asText();
        mvc.perform(patch("/farms/{id}/location", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"provinceCode\":\"52\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.provinceCode").value("52"));
        mvc.perform(patch("/farms/{id}/location", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"provinceCode\":\"99\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/farms/{id}/location", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/farms/{id}/location", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"provinceCode\":null}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.provinceCode").value((String) null));
        mvc.perform(patch("/farms/{id}/location", farm)
                        .header("Authorization", "Bearer " + other.path("token").asText())
                        .contentType("application/json").content("{\"provinceCode\":\"15\"}"))
                .andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=?", farm);
        entities.clear();
        mvc.perform(patch("/farms/{id}/location", farm).header("Authorization", bearer)
                        .contentType("application/json").content("{\"provinceCode\":\"15\"}"))
                .andExpect(status().isForbidden());
    }
}
