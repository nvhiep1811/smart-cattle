package com.smartcattle.core_service.integration.operations.intake;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
class IntakeNewBarnIntegrationTest {
    static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OperationsClock clock;
    record Actor(String token, UUID farm, UUID user, UUID member) { }

    @Test
    void aShortIntakeOpensANewBarnInTheSameStep() throws Exception {
        Actor a = owner();
        Actor bao = worker(a);
        UUID barnA = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng A',2,'ACTIVE')", barnA, a.farm());
        String at = clock.now().plusMinutes(10).withNano(0).format(LOCAL);
        String until = clock.now().plusHours(2).withNano(0).format(LOCAL);

        Map<String, Object> body = new HashMap<>();
        body.put("breed", "Brahman lai");
        body.put("ageMonths", 14);
        body.put("ownTagsUnknown", 3);
        body.put("barnId", barnA);
        body.put("pricePerHead", 18000000);
        body.put("scheduledAt", at);
        body.put("busyUntil", until);
        body.put("assignedMembershipId", bao.member());
        body.put("newBarn", Map.of("name", "Chuồng E", "capacity", 1));

        JsonNode data = call(write(post("/intake-orders"), a), body, 201);
        UUID barnE = jdbc.queryForObject(
                "select id from barns where farm_id=? and name='Chuồng E' and status='ACTIVE' and capacity=1",
                UUID.class, a.farm());
        assertThat(barnE).isNotNull();
        assertThat(data.at("/lines/0/barnId").asText()).isEqualTo(barnA.toString());
        assertThat(data.at("/lines/1/barnId").asText()).isEqualTo(barnA.toString());
        assertThat(data.at("/lines/2/barnId").asText()).isEqualTo(barnE.toString());
    }

    @Test
    void aRefusedIntakeLeavesNoNewBarn() throws Exception {
        Actor a = owner();
        Actor bao = worker(a);
        UUID barnA = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng A',2,'ACTIVE')", barnA, a.farm());
        // ST-BUSY is not in ear_tags stock (so tags.notFree returns it -> 409).
        String at = clock.now().plusMinutes(10).withNano(0).format(LOCAL);
        String until = clock.now().plusHours(2).withNano(0).format(LOCAL);

        Map<String, Object> body = new HashMap<>();
        body.put("breed", "Brahman lai");
        body.put("ageMonths", 14);
        body.put("earTagCodes", List.of("ST-BUSY"));
        body.put("ownTagsUnknown", 2);
        body.put("barnId", barnA);
        body.put("pricePerHead", 18000000);
        body.put("scheduledAt", at);
        body.put("busyUntil", until);
        body.put("assignedMembershipId", bao.member());
        body.put("newBarn", Map.of("name", "Chuồng E", "capacity", 1));

        call(write(post("/intake-orders"), a), body, 409);
        Integer count = jdbc.queryForObject("select count(*) from barns where farm_id=? and name='Chuồng E'",
                Integer.class, a.farm());
        assertThat(count).isZero();
    }

    @Test
    void theNewBarnMustTakeSomeCows() throws Exception {
        Actor a = owner();
        Actor bao = worker(a);
        UUID barnA = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng A',5,'ACTIVE')", barnA, a.farm());
        String at = clock.now().plusMinutes(10).withNano(0).format(LOCAL);
        String until = clock.now().plusHours(2).withNano(0).format(LOCAL);

        Map<String, Object> body = new HashMap<>();
        body.put("breed", "Brahman lai");
        body.put("ageMonths", 14);
        body.put("ownTagsUnknown", 3);
        body.put("barnId", barnA);
        body.put("pricePerHead", 18000000);
        body.put("scheduledAt", at);
        body.put("busyUntil", until);
        body.put("assignedMembershipId", bao.member());
        body.put("newBarn", Map.of("name", "Chuồng E", "capacity", 2));

        JsonNode root = callRaw(write(post("/intake-orders"), a), body, 400);
        assertThat(root.path("message").asText()).contains("Every barn named takes some of the cows");
        Integer count = jdbc.queryForObject("select count(*) from barns where farm_id=? and name='Chuồng E'",
                Integer.class, a.farm());
        assertThat(count).isZero();
    }

    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    Actor owner() throws Exception {
        String n = "inb_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()), UUID.fromString(d.at("/user/memberships/0/id").asText()));
        return a;
    }

    Actor worker(Actor a) throws Exception {
        Actor b = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                member, a.farm(), b.user());
        return new Actor(b.token(), a.farm(), b.user(), member);
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm())
                .header("Idempotency-Key", UUID.randomUUID())
                .with(http -> { http.setRemoteAddr("inb_" + a.user()); return http; });
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        return callRaw(r, body, code).path("data");
    }

    JsonNode callRaw(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString());
    }
}
