package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a_uc12_health_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a_uc12_health_verify",
        "spring.datasource.hikari.schema=phase3a_uc12_health_verify",
        "spring.data.redis.database=15"})
@AutoConfigureMockMvc
@Transactional
class HealthReportIntegrationTest {
    private static final String REPORT = "/reports/health";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    record Actor(UUID user, UUID farm, String bearer) { }

    private Actor owner() throws Exception {
        String name = "health_report_" + UUID.randomUUID().toString().replace("-", "");
        String body = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name,
                                "email", name + "@example.test", "password", "StrongPass!123",
                                "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(body).path("data");
        return new Actor(UUID.fromString(data.at("/user/id").asText()),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                "Bearer " + data.path("token").asText());
    }

    private Actor worker(Actor owner) throws Exception {
        Actor identity = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farm(), identity.user());
        return new Actor(identity.user(), owner.farm(), identity.bearer());
    }

    private String adminBearer() {
        String name = "health_admin_" + UUID.randomUUID().toString().replace("-", "");
        User admin = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
        return "Bearer " + tokens.generateToken(admin);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor actor) {
        return request.header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm());
    }

    private JsonNode call(MockHttpServletRequestBuilder request, int expected) throws Exception {
        String body = mvc.perform(request).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString();
        return json.readTree(body).path("data");
    }

    private UUID cattle(Actor actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status)
                VALUES (?,?,?,'Brahman','FEMALE','2024-01-01','ACTIVE')
                """, id, actor.farm(), "H" + id.toString().replace("-", ""));
        jdbc.update("""
                INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                    initial_weight_kg,initial_health_status,created_by)
                VALUES (?,?,?,'Purchased','2025-01-01',100,200,'HEALTHY',?)
                """, UUID.randomUUID(), actor.farm(), id, actor.user());
        return id;
    }

    private UUID observation(Actor actor, UUID cattle, String at, String severity, String symptoms) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO health_records(id,farm_id,cattle_id,observed_at,symptoms,temperature,severity,follow_up,note,created_by)
                VALUES (?,?,?,?,?,38.6,?,'Observe again','Recorded note',?)
                """, id, actor.farm(), cattle, Timestamp.valueOf(at), symptoms, severity, actor.user());
        return id;
    }

    private void treatment(Actor actor, UUID cattle, UUID healthRecord, String at) {
        jdbc.update("""
                INSERT INTO treatment_records(id,farm_id,cattle_id,health_record_id,condition_description,dosage,started_at,created_by)
                VALUES (?,?,?,?,?,?,?,?)
                """, UUID.randomUUID(), actor.farm(), cattle, healthRecord,
                "Recorded condition", "Recorded dosage", Timestamp.valueOf(at), actor.user());
    }

    private void vaccination(Actor actor, UUID cattle, String at) {
        jdbc.update("""
                INSERT INTO vaccination_records(id,farm_id,cattle_id,vaccine_name,dosage,vaccinated_at,created_by)
                VALUES (?,?,?,'Vaccine A','2 ml',?,?)
                """, UUID.randomUUID(), actor.farm(), cattle, Timestamp.valueOf(at), actor.user());
    }

    @Test
    void healthReportCountsRecordedSeverityAndPagesObservations() throws Exception {
        Actor actor = owner();
        UUID cattle = cattle(actor);
        observation(actor, cattle, "2026-01-02 08:00:00", "MILD", "Recorded symptoms A");
        observation(actor, cattle, "2026-01-02 09:00:00", "MODERATE", "Recorded symptoms B");
        observation(actor, cattle, "2026-01-02 10:00:00", "SEVERE", "Recorded symptoms C");

        JsonNode report = call(as(get(REPORT + "?from=2026-01-01&to=2026-02-01&size=2"), actor), 200);

        assertThat(report.path("farmId").asText()).isEqualTo(actor.farm().toString());
        assertThat(report.path("observationCount").asLong()).isEqualTo(3);
        assertThat(report.path("treatmentCount").asLong()).isZero();
        assertThat(report.path("vaccinationCount").asLong()).isZero();
        assertThat(report.path("bySeverity").findValuesAsText("severity"))
                .containsExactlyInAnyOrder("MILD", "MODERATE", "SEVERE");
        assertThat(report.path("bySeverity").findValuesAsText("count")).containsExactlyInAnyOrder("1", "1", "1");
        assertThat(report.at("/observations/page/totalElements").asLong()).isEqualTo(3);
        assertThat(report.at("/observations/page/size").asInt()).isEqualTo(2);
        assertThat(report.at("/observations/items")).hasSize(2);
        assertThat(report.at("/observations/items/0/symptoms").asText()).isEqualTo("Recorded symptoms C");
        assertThat(report.at("/observations/items/1/symptoms").asText()).isEqualTo("Recorded symptoms B");
    }

    @Test
    void healthReportUsesEachEventTimestampAndHalfOpenBounds() throws Exception {
        Actor actor = owner();
        UUID cattle = cattle(actor);
        UUID fromObservation = observation(actor, cattle, "2026-06-01 00:00:00", "MILD", "At inclusive start");
        observation(actor, cattle, "2026-06-02 23:59:59", "MODERATE", "Before exclusive end");
        observation(actor, cattle, "2026-06-03 00:00:00", "SEVERE", "At exclusive end");
        observation(actor, cattle, "2026-05-31 23:59:59", "MILD", "Before start");
        UUID health = fromObservation;
        treatment(actor, cattle, health, "2026-06-01 00:00:00");
        treatment(actor, cattle, health, "2026-06-03 00:00:00");
        vaccination(actor, cattle, "2026-06-01 00:00:00");
        vaccination(actor, cattle, "2026-06-03 00:00:00");

        JsonNode report = call(as(get(REPORT + "?from=2026-06-01&to=2026-06-03"), actor), 200);

        assertThat(report.path("observationCount").asLong()).isEqualTo(2);
        assertThat(report.path("treatmentCount").asLong()).isEqualTo(1);
        assertThat(report.path("vaccinationCount").asLong()).isEqualTo(1);
    }

    @Test
    void healthReportDoesNotInferDiagnosisOrJoinMultiplyEvents() throws Exception {
        Actor actor = owner();
        UUID cattle = cattle(actor);
        UUID health = observation(actor, cattle, "2026-07-10 12:00:00", "MILD", "Skin looks irritated");
        treatment(actor, cattle, health, "2026-07-10 13:00:00");
        treatment(actor, cattle, health, "2026-07-10 14:00:00");
        vaccination(actor, cattle, "2026-07-10 15:00:00");
        vaccination(actor, cattle, "2026-07-10 16:00:00");
        vaccination(actor, cattle, "2026-07-10 17:00:00");

        JsonNode report = call(as(get(REPORT + "?from=2026-07-01&to=2026-08-01"), actor), 200);

        assertThat(report.path("observationCount").asLong()).isEqualTo(1);
        assertThat(report.path("treatmentCount").asLong()).isEqualTo(2);
        assertThat(report.path("vaccinationCount").asLong()).isEqualTo(3);
        assertThat(report.at("/observations/items")).hasSize(1);
        assertThat(report.at("/observations/items/0/symptoms").asText()).isEqualTo("Skin looks irritated");
        assertThat(report.at("/observations/items/0/severity").asText()).isEqualTo("MILD");
        assertThat(report.at("/observations/items/0/diagnosis").isMissingNode()).isTrue();
    }

    @Test
    void healthReportRejectsInvalidPeriodAndPaging() throws Exception {
        Actor actor = owner();
        assertInvalid(actor, "?from=2026-01-01&to=2026-02-01&from=2026-01-02");
        assertInvalid(actor, "?from=2026-01-01&to=2026-02-01&unknown=x");
        assertInvalid(actor, "?from=2026-01-01");
        assertInvalid(actor, "?from=not-a-date&to=2026-02-01");
        assertInvalid(actor, "?from=2026-02-01&to=2026-01-01");
        assertInvalid(actor, "?from=2026-01-01&to=2027-01-03");
        assertInvalid(actor, "?from=2026-01-01&to=2026-02-01&page=-1");
        assertInvalid(actor, "?from=2026-01-01&to=2026-02-01&size=51");
    }

    @Test
    void workerForeignFarmAndAdministratorAreDenied() throws Exception {
        Actor actor = owner();
        Actor worker = worker(actor);
        Actor foreignOwner = owner();

        mvc.perform(as(get(REPORT + "?from=2026-01-01&to=2026-02-01"), worker))
                .andExpect(status().isForbidden());
        mvc.perform(as(get(REPORT + "?from=2026-01-01&to=2026-02-01"),
                        new Actor(foreignOwner.user(), actor.farm(), foreignOwner.bearer())))
                .andExpect(status().isForbidden());
        mvc.perform(get(REPORT + "?from=2026-01-01&to=2026-02-01")
                        .header("Authorization", adminBearer()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isForbidden());
    }

    private void assertInvalid(Actor actor, String query) throws Exception {
        mvc.perform(as(get(REPORT + query), actor)).andExpect(status().isBadRequest());
    }
}
