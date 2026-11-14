package com.smartcattle.core_service.integration.operations.feeding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real HTTP/SQL tests. Main owns execution against the isolated test database. */
@SpringBootTest(properties = {"spring.data.redis.database=15"})
@AutoConfigureMockMvc
@Import(LifecycleTestSupport.BusinessTime.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class LifecycleTestSupport {
    @TestConfiguration
    public static class BusinessTime {
        @Bean @Primary
        OperationsClock lifecycleClock() {
            return new OperationsClock(Clock.fixed(Instant.parse("2026-09-09T15:00:00Z"),
                    ZoneId.of("Asia/Ho_Chi_Minh")));
        }
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper json;
    @Autowired protected JdbcTemplate jdbc;

    protected record Actor(UUID user, UUID farm, UUID member, String token) { }

    protected String schemaName() {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("smartcattle_test");
        String schema = jdbc.queryForObject("select current_schema()", String.class);
        assertThat(schema).matches("agent_quota_it_[a-f0-9]{32}");
        return schema;
    }

    protected Actor owner() throws Exception {
        schemaName();
        String name = "life_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = json.readTree(mvc.perform(post("/test/farms")
                .with(r -> { r.setRemoteAddr(name); return r; }).contentType("application/json")
                .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                        "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID farm = UUID.fromString(data.at("/user/memberships/0/farmId").asText());
        UUID user = UUID.fromString(data.at("/user/id").asText());
        return new Actor(user, farm, jdbc.queryForObject(
                "select id from farm_memberships where farm_id=? and user_id=?", UUID.class, farm, user),
                "Bearer " + data.path("token").asText());
    }

    protected Actor worker(Actor owner) throws Exception {
        Actor identity = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                member, owner.farm(), identity.user());
        return new Actor(identity.user(), owner.farm(), member, identity.token());
    }

    protected JsonNode send(Actor actor, MockHttpServletRequestBuilder request, String key, Object body, int expected)
            throws Exception {
        return json.readTree(mvc.perform(request.header("Authorization", actor.token())
                .header("X-Farm-Id", actor.farm()).header("Idempotency-Key", key)
                .with(r -> { r.setRemoteAddr(actor.user().toString()); return r; })
                .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    protected JsonNode write(Actor actor, String route, Object body, int expected) throws Exception {
        return send(actor, post(route), UUID.randomUUID().toString(), body, expected);
    }

    protected JsonNode change(Actor actor, String route, Object body, int expected) throws Exception {
        return send(actor, patch(route), UUID.randomUUID().toString(), body, expected);
    }

    protected JsonNode read(Actor actor, String route) throws Exception {
        return send(actor, get(route), UUID.randomUUID().toString(), Map.of(), 200);
    }

    protected int responseStatus(Actor actor, String route, String key, Object body) throws Exception {
        return mvc.perform(post(route).header("Authorization", actor.token()).header("X-Farm-Id", actor.farm())
                .header("Idempotency-Key", key).contentType("application/json")
                .content(json.writeValueAsString(body))).andReturn().getResponse().getStatus();
    }

    protected List<Integer> race(Callable<Integer> first, Callable<Integer> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2), start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return first.call(); });
            var b = pool.submit(() -> { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return second.call(); });
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            } finally {
                start.countDown();
                a.cancel(true); b.cancel(true); pool.shutdownNow();
            }
        }
    }

    protected UUID barn(Actor actor) throws Exception {
        return UUID.fromString(write(actor, "/barns", Map.of("name", "B" + UUID.randomUUID(), "capacity", 20), 201)
                .path("id").asText());
    }

    protected UUID cow(Actor actor, UUID barn) throws Exception {
        var body = new HashMap<String, Object>(Map.of("code", "L" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        body.put("barnId", barn);
        return UUID.fromString(write(actor, "/cattle", body, 201).path("id").asText());
    }
}
