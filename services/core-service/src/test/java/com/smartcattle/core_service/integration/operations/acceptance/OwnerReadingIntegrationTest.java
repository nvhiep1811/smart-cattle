package com.smartcattle.core_service.integration.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Đợt 1c (5.8 & 5.7): Owner records weight, temperature, and condition (strictly no photos) directly on any active cow.
 */
@SpringBootTest(properties = {
        "spring.flyway.default-schema=owner_reading_verify",
        "spring.jpa.properties.hibernate.default_schema=owner_reading_verify",
        "spring.datasource.hikari.schema=owner_reading_verify"
})
@AutoConfigureMockMvc
class OwnerReadingIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    record Actor(String token, UUID farm, UUID user, UUID member) { }

    @Test
    void ownerRecordsNormalWeightTempAndHealthyImmediatelyWithNoPhotoHeading() throws Exception {
        Actor owner = owner();
        UUID cow = admitCow(owner, "OR-001");

        String key = UUID.randomUUID().toString();
        Map<String, Object> body = Map.of(
                "weightKg", 428.5,
                "temperature", 38.6,
                "healthy", true
        );
        JsonNode res = call(as(post("/cattle/" + cow + "/owner-readings"), owner).header("Idempotency-Key", key), body, 201);
        assertThat(res.path("caseOpened").asBoolean()).isFalse();
        assertThat(res.path("healthRecordId").isTextual()).isTrue();

        // Idempotency replay returns identical record without duplicating weight or health rows.
        JsonNode replay = call(as(post("/cattle/" + cow + "/owner-readings"), owner).header("Idempotency-Key", key), body, 201);
        assertThat(replay.path("healthRecordId").asText()).isEqualTo(res.path("healthRecordId").asText());

        String symptoms = jdbc.queryForObject("SELECT symptoms FROM health_records WHERE id = ?::uuid",
                String.class, res.path("healthRecordId").asText());
        assertThat(symptoms).startsWith("Chủ trại ghi · không ảnh · ");
        assertThat(symptoms).endsWith(": khoẻ");

        Integer weightRows = jdbc.queryForObject(
                "SELECT count(*) FROM growth_records WHERE farm_id = ? AND cattle_id = ? AND weight_kg = 428.5",
                Integer.class, owner.farm(), cow);
        assertThat(weightRows).isEqualTo(1);

        Integer openCases = jdbc.queryForObject(
                "SELECT count(*) FROM health_cases WHERE farm_id = ? AND cattle_id = ? AND status <> 'RECOVERED'",
                Integer.class, owner.farm(), cow);
        assertThat(openCases).isEqualTo(0);
    }

    @Test
    void feverWithHealthyIsRejectedWithHealthyPrefix() throws Exception {
        Actor owner = owner();
        UUID cow = admitCow(owner, "OR-002");

        String raw = mvc.perform(write(post("/cattle/" + cow + "/owner-readings"), owner)
                .contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("temperature", 39.5, "healthy", true))))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(raw).path("message").asText()).startsWith("healthy:");
    }

    @Test
    void symptomsAndFeverOpenHealthCaseAndMoveToIsolationKeepingLot() throws Exception {
        Actor owner = owner();
        UUID cow = admitCow(owner, "OR-003");
        UUID originalLot = jdbc.queryForObject("SELECT production_batch_id FROM cattle WHERE id = ?", UUID.class, cow);
        UUID isoBarn = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id, farm_id, name, capacity, status, purpose) VALUES (?, ?, 'Cách ly 1c', 5, 'ACTIVE', 'ISOLATION')",
                isoBarn, owner.farm());

        JsonNode res = call(write(post("/cattle/" + cow + "/owner-readings"), owner), Map.of(
                "temperature", 40.1,
                "signs", List.of("SKIN_NODULES"),
                "isolationBarnId", isoBarn
        ), 201);
        assertThat(res.path("caseOpened").asBoolean()).isTrue();
        assertThat(res.path("isolationBarnId").asText()).isEqualTo(isoBarn.toString());

        UUID currentBarn = jdbc.queryForObject("SELECT barn_id FROM cattle WHERE id = ?", UUID.class, cow);
        UUID currentLot = jdbc.queryForObject("SELECT production_batch_id FROM cattle WHERE id = ?", UUID.class, cow);
        assertThat(currentBarn).isEqualTo(isoBarn);
        assertThat(currentLot).isEqualTo(originalLot);

        Integer cases = jdbc.queryForObject(
                "SELECT count(*) FROM health_cases WHERE farm_id = ? AND cattle_id = ?",
                Integer.class, owner.farm(), cow);
        assertThat(cases).isGreaterThanOrEqualTo(1);
    }

    @Test
    void emptyReadingWorkerAccessAndCrossFarmAreDenied() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        Actor otherOwner = owner();
        UUID cow = admitCow(owner, "OR-004");

        // Empty body -> 400
        call(write(post("/cattle/" + cow + "/owner-readings"), owner), Map.of(), 400);
        // Worker -> 403
        call(write(post("/cattle/" + cow + "/owner-readings"), worker), Map.of("weightKg", 400), 403);
        // Cross-farm owner -> 404
        call(write(post("/cattle/" + cow + "/owner-readings"), otherOwner), Map.of("weightKg", 400), 404);
    }

    private UUID admitCow(Actor owner, String tagCode) throws Exception {
        UUID barn = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id, farm_id, name, capacity, status) VALUES (?, ?, ?, 10, 'ACTIVE')",
                barn, owner.farm(), "Chuồng " + tagCode);
        call(write(post("/intake-orders/self"), owner), Map.of(
                "breed", "Brahman",
                "ageMonths", 16,
                "sex", "MALE",
                "pricePerHead", 11000000,
                "barnId", barn,
                "cows", List.of(Map.of("tagSource", "ON_COW", "earTagCode", tagCode, "weightKg", 390))
        ), 201);
        return jdbc.queryForObject("SELECT id FROM cattle WHERE farm_id = ? AND code = ?",
                UUID.class, owner.farm(), tagCode);
    }

    private Actor owner() throws Exception {
        String key = "or_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(key); return r; }),
                Map.of("username", key, "email", key + "@example.test", "password", "StrongPass!123", "farmName", key), 201);
        return new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()), UUID.fromString(d.at("/user/memberships/0/id").asText()));
    }

    private Actor worker(Actor owner) throws Exception {
        Actor b = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id, farm_id, user_id, farm_role, status) VALUES (?, ?, ?, 'FIELD_WORKER', 'ACTIVE')",
                member, owner.farm(), b.user());
        return new Actor(b.token(), owner.farm(), b.user(), member);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, Actor who) {
        return req.header("Authorization", "Bearer " + who.token()).header("X-Farm-Id", who.farm())
                .with(http -> { http.setRemoteAddr("or_" + who.user()); return http; });
    }

    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder req, Actor who) {
        return as(req, who).header("Idempotency-Key", UUID.randomUUID());
    }

    private JsonNode call(MockHttpServletRequestBuilder req, Object body, int expected) throws Exception {
        if (body != null) req.contentType("application/json").content(json.writeValueAsBytes(body));
        var res = mvc.perform(req).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(res).path("data");
    }
}
