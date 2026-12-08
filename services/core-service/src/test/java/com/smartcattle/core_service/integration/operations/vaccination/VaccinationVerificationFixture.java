package com.smartcattle.core_service.integration.operations.vaccination;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Isolated
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class VaccinationVerificationFixture {
    // Subclasses execute in isolation and rebuild this fixture context after each class.
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void dropOwnedSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    record Actor(String token, UUID farm, UUID user) {}

    Actor owner() throws Exception {
        String name = "verification_" + UUID.randomUUID().toString().replace("-", "");
        var data = call(post("/test/farms").with(request -> {request.setRemoteAddr(name); return request;}),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201);
        return new Actor(data.path("token").asText(), UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }
    Actor worker(Actor owner) throws Exception {
        Actor actor = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farm(), actor.user());
        return new Actor(actor.token(), owner.farm(), actor.user());
    }
    UUID membership(Actor actor) {
        return jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, actor.farm(), actor.user());
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor actor) {
        return request.header("Authorization", "Bearer " + actor.token()).header("X-Farm-Id", actor.farm())
                .with(http->{http.setRemoteAddr("vaccination_fixture_"+actor.user());return http;});
    }
    JsonNode call(MockHttpServletRequestBuilder request, Object body, int code) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor actor, String path, Object body, int code) throws Exception {
        return call(as(post(path), actor).header("Idempotency-Key", UUID.randomUUID()), body, code);
    }
    JsonNode read(Actor actor, String path) throws Exception {return call(as(get(path), actor), null, 200);}
    UUID cattle(Actor actor) throws Exception {
        return UUID.fromString(write(actor, "/cattle", Map.of("code", "V" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText());
    }
    UUID schedule(Actor owner, UUID cattle, Actor assigned) throws Exception {
        var body = new HashMap<String, Object>(Map.of("targetScope", "CATTLE", "cattleIds", List.of(cattle),
                "vaccineName", "Vaccine A", "preventedDisease", "Disease A", "plannedDosage", "2 ml", "scheduledDate", "2026-01-02",
                "scheduledTime","09:00","durationMinutes",30));
        if (assigned != null) body.put("assignedMembershipId", membership(assigned));
        return UUID.fromString(write(owner, "/vaccination-schedules", body, 201).path("id").asText());
    }
    Map<String, Object> actual(UUID cattle) {
        return new HashMap<>(Map.of("cattleId", cattle, "vaccineName", "Vaccine A", "dosage", "2 ml",
                "vaccinatedAt", "2026-01-02T10:00:00", "vaccineLot", "LOT-1", "reaction", "None"));
    }
    Map<String, Object> session(UUID schedule, UUID assignee) {
        var body = new HashMap<String, Object>(Map.of("productCode", "VACCINE-A", "vaccineName", "Vaccine A", "doseDefinition", "2 ml"));
        if (schedule != null) body.put("scheduleId", schedule);
        if (assignee != null) body.put("assignedMembershipId", assignee);
        return body;
    }
    JsonNode open(Actor actor, JsonNode session) throws Exception {
        return write(actor, "/vaccination-execution-sessions/" + session.path("id").asText() + "/open",
                Map.of("expectedVersion", session.path("version").asLong()), 200);
    }
    JsonNode verification(Actor actor, UUID record) throws Exception {
        return read(actor, "/vaccination-records/verification?recordIds=" + record).path(record.toString());
    }
}
