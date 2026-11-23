package com.smartcattle.core_service.integration.operations.fcr;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture.Actor;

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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FcrOperationalAccessIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    private static final String FROM = "2026-09-01T00:00:00", TO = "2026-09-02T00:00:00";

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor a) {
        return request.header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                .with(r -> { r.setRemoteAddr(a.user().toString()); return r; });
    }
    private JsonNode write(Actor a, String route, Object body, int expected) throws Exception {
        return json.readTree(mvc.perform(as(post(route), a).header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    private JsonNode read(Actor a, UUID batch, int expected) throws Exception {
        return json.readTree(mvc.perform(as(get("/production-batches/" + batch + "/fcr")
                        .param("from", FROM).param("to", TO), a)).andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsString()).path("data");
    }
    private UUID batch(Actor a) throws Exception {
        return UUID.fromString(write(a, "/production-batches", Map.of("name", "FCR fixture", "startDate", "2026-01-01"), 201)
                .path("id").asString());
    }

    @Test void workerReadsSameOperationalFcrAsOwnerButCannotExportOrConfirm() throws Exception {
        Actor a = owner(), w = worker(a);
        UUID batch = batch(a);
        var body = new HashMap<String, Object>(Map.of("code", "F" + UUID.randomUUID(), "breed", "Brahman",
                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        body.put("productionBatchId", batch);
        String cattle = write(a, "/cattle", body, 201).path("id").asString();
        write(a, "/cattle/" + cattle + "/growth-records", Map.of("measuredAt", FROM, "weightKg", 200), 201);
        write(a, "/cattle/" + cattle + "/growth-records", Map.of("measuredAt", TO, "weightKg", 220), 201);
        String feed = write(a, "/feed-types", Map.of("name", "Feed fixture", "unit", "kg", "referencePrice", 2), 201)
                .path("id").asString();
        write(a, "/daily-feed-logs", Map.of("productionBatchId", batch, "feedTypeId", feed,
                "actualQuantity", 100, "fedAt", "2026-09-01T08:00:00"), 201);
        Map<String, Object> period = Map.of("from", FROM, "to", TO, "confirmed", true);
        String confirmation = "/production-batches/" + batch + "/feed-completeness-confirmations";
        write(a, confirmation, period, 201);
        var ownerResult = read(a, batch, 200);
        var workerResult = read(w, batch, 200);
        assertThat(workerResult).isEqualTo(ownerResult);
        assertThat(workerResult.path("fcr").decimalValue()).isEqualByComparingTo("5");
        assertThat(workerResult.path("totalFeedKg").decimalValue()).isEqualByComparingTo("100");
        assertThat(workerResult.path("totalGainKg").decimalValue()).isEqualByComparingTo("20");
        assertThat(workerResult.path("boundaries")).hasSize(1);
        write(w, confirmation, period, 403);
        for (String format : List.of("pdf", "xlsx")) {
            var export = get("/reports/fcr/export").param("batchId", batch.toString()).param("from", FROM)
                    .param("to", TO).param("format", format);
            mvc.perform(as(export, w)).andExpect(status().isForbidden());
            mvc.perform(as(get("/reports/fcr/export").param("batchId", batch.toString()).param("from", FROM)
                    .param("to", TO).param("format", format), a)).andExpect(status().isOk());
        }
    }

    @Test void workerGetsNullRatioAndReasonsWithoutCreatingConfirmation() throws Exception {
        Actor a = owner(), w = worker(a);
        UUID batch = batch(a);
        var result = read(w, batch, 200);
        assertThat(result.path("fcr").isNull()).isTrue();
        assertThat(result.path("reasons").toString()).contains("NO_FEED_DATA", "FEED_NOT_CONFIRMED", "NO_CATTLE");
        assertThat(jdbc.queryForObject("select count(*) from feed_completeness_confirmations where farm_id=?",
                Integer.class, a.farm())).isZero();
    }

    @Test void otherFarmBatchAndMissingBatchHaveSameNotFoundAndRevocationBlocksFurtherReads() throws Exception {
        Actor a = owner(), w = worker(a), other = owner();
        UUID batch = batch(a), foreignBatch = batch(other);
        read(w, foreignBatch, 404);
        read(w, UUID.randomUUID(), 404);
        read(new Actor(other.user(), a.farm(), other.membership(), other.bearer()), batch, 403);
        jdbc.update("update farm_memberships set status='DISABLED' where id=?", w.membership());
        read(w, batch, 403);
        jdbc.update("update farms set status='SUSPENDED' where id=?", a.farm());
        read(a, batch, 403);
    }
}
