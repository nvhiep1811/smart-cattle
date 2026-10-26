package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.flyway.default-schema=phase2a4d_growth_verify",
        "spring.jpa.properties.hibernate.default_schema=phase2a4d_growth_verify",
        "spring.datasource.hikari.schema=phase2a4d_growth_verify", "spring.data.redis.database=15"})
@AutoConfigureMockMvc
class GrowthReportIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoSpyBean JdbcTemplate jdbc;

    private static final String REPORT = "/reports/growth?from=2026-02-01&to=2026-03-01";

    record Actor(String token, UUID farm, UUID user) { }

    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("phase2a4d_growth_verify");
        String name = "growth_" + UUID.randomUUID().toString().replace("-", "");
        var data = call(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; }),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201);
        return new Actor(data.path("token").asText(), UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor actor) {
        return request.header("Authorization", "Bearer " + actor.token()).header("X-Farm-Id", actor.farm());
    }

    JsonNode call(MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString()).path("data");
    }

    UUID cattle(Actor actor) throws Exception {
        return UUID.fromString(call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", "G" + UUID.randomUUID(), "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                        "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                        "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText());
    }

    void weigh(Actor actor, UUID cattle, String at, int weight) throws Exception {
        call(as(post("/cattle/" + cattle + "/growth-records"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("measuredAt", at, "weightKg", weight), 201);
    }

    @Test void periodKeepsOutsidePredecessorAndMatchesCattleHistory() throws Exception {
        var actor = owner();
        UUID cattle = cattle(actor);
        weigh(actor, cattle, "2026-02-01T00:00:00", 231);
        weigh(actor, cattle, "2026-02-01T12:00:00", 232);
        weigh(actor, cattle, "2026-02-02T00:00:00", 230);
        weigh(actor, cattle, "2026-03-01T00:00:00", 240);
        // Backdated predecessor must recalculate the February successor in both APIs.
        weigh(actor, cattle, "2026-01-31T00:00:00", 229);
        var report = call(as(get(REPORT), actor), null, 200);
        var rows = report.path("measurements").path("items");
        assertThat(report.at("/measurements/page/totalElements").asLong()).isEqualTo(3);
        assertThat(rows.get(0).path("adgKgPerDay").decimalValue()).isEqualByComparingTo("2");
        assertThat(rows.get(1).path("adgKgPerDay").isNull()).isTrue();
        assertThat(rows.get(2).path("adgKgPerDay").decimalValue()).isEqualByComparingTo("-2");
        var history = call(as(get("/cattle/" + cattle + "/growth-records"), actor), null, 200).path("items");
        assertThat(rows.get(0)).isEqualTo(history.get(1));
        assertThat(rows.get(1)).isEqualTo(history.get(2));
        assertThat(rows.get(2)).isEqualTo(history.get(3));
    }

    @Test void paginationIsStableAtTiedTimesAndCattleFilterIsApplied() throws Exception {
        var actor = owner();
        UUID first = cattle(actor), second = cattle(actor);
        weigh(actor, first, "2026-02-01T00:00:00", 231);
        weigh(actor, second, "2026-02-01T00:00:00", 262);
        var all = call(as(get(REPORT), actor), null, 200).at("/measurements/items");
        var page0 = call(as(get(REPORT + "&size=1"), actor), null, 200);
        var page1 = call(as(get(REPORT + "&size=1&page=1"), actor), null, 200);
        assertThat(page0.at("/measurements/items/0")).isEqualTo(all.get(0));
        assertThat(page1.at("/measurements/items/0")).isEqualTo(all.get(1));
        assertThat(page1.at("/measurements/page/totalElements").asLong()).isEqualTo(2);
        assertThat(call(as(get(REPORT + "&page=9"), actor), null, 200).at("/measurements/items").isEmpty()).isTrue();
        var filtered = call(as(get(REPORT + "&cattleId=" + second), actor), null, 200);
        assertThat(filtered.at("/measurements/page/totalElements").asLong()).isEqualTo(1);
        assertThat(filtered.at("/measurements/items/0/cattleId").asText()).isEqualTo(second.toString());
        assertThat(filtered.at("/measurements/items/0/adgKgPerDay").decimalValue()).isEqualByComparingTo("2");
    }

    @Test void tenantAndRoleChecksRejectCrossFarmAndRevokedAccess() throws Exception {
        var actor = owner();
        var other = owner();
        UUID foreignCattle = cattle(other);
        weigh(other, foreignCattle, "2026-02-01T00:00:00", 231);
        assertThat(call(as(get(REPORT), actor), null, 200).at("/measurements/page/totalElements").asLong()).isZero();
        call(as(get(REPORT + "&cattleId=" + foreignCattle), actor), null, 404);
        call(get(REPORT).header("Authorization", "Bearer " + actor.token()).header("X-Farm-Id", other.farm()), null, 403);
        call(get(REPORT).header("Authorization", "Bearer " + actor.token()), null, 400);
        call(get(REPORT), null, 401);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?", actor.farm(), actor.user());
        call(as(get(REPORT), actor), null, 403);
        jdbc.update("update farm_memberships set farm_role='FARM_OWNER',status='DISABLED' where farm_id=? and user_id=?", actor.farm(), actor.user());
        call(as(get(REPORT), actor), null, 403);
    }

    @Test void historicalTerminalCattleRemainVisibleAndDeletedCattleAreExcluded() throws Exception {
        var actor = owner();
        for (String state : List.of("SOLD", "EXITED")) {
            UUID cattle = cattle(actor);
            weigh(actor, cattle, "2026-02-01T00:00:00", 231);
            jdbc.update("update cattle set status=? where farm_id=? and id=?", state, actor.farm(), cattle);
        }
        UUID deleted = cattle(actor);
        weigh(actor, deleted, "2026-02-01T00:00:00", 231);
        jdbc.update("update cattle set deleted_at=now() where farm_id=? and id=?", actor.farm(), deleted);
        assertThat(call(as(get(REPORT), actor), null, 200).at("/measurements/page/totalElements").asLong()).isEqualTo(2);
        call(as(get(REPORT + "&cattleId=" + deleted), actor), null, 404);
        jdbc.update("update farms set status='SUSPENDED' where id=?", actor.farm());
        call(as(get(REPORT), actor), null, 403);
    }

    @Test void invalidPeriodAndPaginationAreRejected() throws Exception {
        var actor = owner();
        for (String query : List.of("", "?from=2026-02-01", "?from=bad&to=2026-03-01",
                "?from=2026-03-01&to=2026-02-01", "?from=2026-02-01&to=2026-02-01",
                "?from=2024-01-01&to=2026-01-01")) {
            call(as(get("/reports/growth" + query), actor), null, 400);
        }
        for (String suffix : List.of("&page=-1", "&size=0", "&size=51", "&cattleId=bad")) {
            call(as(get(REPORT + suffix), actor), null, 400);
        }
        call(as(get("/reports/growth?from=2024-01-01&to=2025-01-01"), actor), null, 200);
        call(as(get("/reports/growth?from=2024-01-01&to=2025-01-02"), actor), null, 400);
    }

    @Test void concurrentMeasurementDoesNotSplitCountAndRowsSnapshot() throws Exception {
        var actor = owner();
        UUID cattle = cattle(actor);
        weigh(actor, cattle, "2026-02-01T00:00:00", 231);
        var armed = new AtomicBoolean(true);
        // Keep the real count/query; only schedule an independent committed writer between them.
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            String sql = invocation.getArgument(0);
            if (sql.startsWith("SELECT count(*) FROM growth_records g") && armed.compareAndSet(true, false)) {
                try (var executor = Executors.newSingleThreadExecutor()) {
                    executor.submit(() -> jdbc.update("""
                            INSERT INTO growth_records(id,farm_id,cattle_id,measured_at,weight_kg,created_by)
                            VALUES (?,?,?,'2026-02-02T00:00:00',232,?)
                            """, UUID.randomUUID(), actor.farm(), cattle, actor.user())).get(10, TimeUnit.SECONDS);
                }
            }
            return result;
        }).when(jdbc).queryForObject(anyString(), eq(Long.class), any(Object[].class));
        try {
            var report = call(as(get(REPORT), actor), null, 200);
            assertThat(report.at("/measurements/page/totalElements").asLong()).isEqualTo(1);
            assertThat(report.at("/measurements/items").size()).isEqualTo(1);
            var next = call(as(get(REPORT), actor), null, 200);
            assertThat(next.at("/measurements/page/totalElements").asLong()).isEqualTo(2);
            assertThat(next.at("/measurements/items").size()).isEqualTo(2);
        } finally {
            reset(jdbc);
        }
    }
}
