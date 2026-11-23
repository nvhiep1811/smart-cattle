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

/**
 * FCR between two weigh rounds, as a farm keeps it: the lot is weighed in the morning of the first and the last day
 * (never at 00:00), one animal is sold and one dies in between, one joins from intake in between. Every weighing
 * counts for its business day, a sale counts its sale weight, a death its last weighing, a late joiner its intake
 * weight; their feed stays in the ratio.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FcrWeighRoundIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    private static final String FROM = "2026-09-01T00:00:00", TO = "2026-09-11T00:00:00";

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor a) {
        return request.header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; });
    }
    private JsonNode write(Actor a, String route, Object body, int expected) throws Exception {
        return json.readTree(mvc.perform(as(post(route), a).header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    private JsonNode read(Actor a, String route) throws Exception {
        return json.readTree(mvc.perform(as(get(route).param("from", FROM).param("to", TO), a))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }
    private UUID lot(Actor a) throws Exception {
        return UUID.fromString(write(a, "/production-batches", Map.of("name", "Round fixture", "startDate", "2026-01-01"), 201)
                .path("id").asString());
    }
    private String cow(Actor a, UUID lot, String entry, int kg) throws Exception {
        var body = new HashMap<String, Object>(Map.of("code", "R" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", entry,
                "purchasePrice", 1000, "initialWeightKg", kg, "initialHealthStatus", "HEALTHY"));
        body.put("productionBatchId", lot);
        return write(a, "/cattle", body, 201).path("id").asString();
    }
    private void weigh(Actor a, String cow, String at, int kg) throws Exception {
        write(a, "/cattle/" + cow + "/growth-records", Map.of("measuredAt", at, "weightKg", kg), 201);
    }
    private void feed(Actor a, UUID lot, int kg) throws Exception {
        String type = write(a, "/feed-types", Map.of("name", "Round feed " + UUID.randomUUID(), "unit", "kg",
                "referencePrice", 10), 201).path("id").asString();
        for (String day : List.of("2026-09-02", "2026-09-05", "2026-09-09"))
            write(a, "/daily-feed-logs", Map.of("productionBatchId", lot, "feedTypeId", type,
                    "actualQuantity", kg / 3.0, "fedAt", day + "T07:00:00"), 201);
    }

    @Test void weighRoundsDuringTheDayGiveFcrWithASaleADeathAndALateJoiner() throws Exception {
        Actor a = owner();
        UUID lot = lot(a);
        String stays = cow(a, lot, "2026-01-01", 280), sold = cow(a, lot, "2026-01-01", 290),
                dead = cow(a, lot, "2026-01-01", 295), late = cow(a, lot, "2026-09-04", 250);
        // Round 1, the morning of 01/09.
        weigh(a, stays, "2026-09-01T09:30:00", 300);
        weigh(a, sold, "2026-09-01T09:40:00", 300);
        weigh(a, dead, "2026-09-01T09:50:00", 300);
        // A sick animal is weighed more often; only its last weighing before death counts.
        weigh(a, dead, "2026-09-02T16:00:00", 301);
        weigh(a, dead, "2026-09-03T07:00:00", 302);
        var preview = write(a, "/sale-transactions/preview", Map.of("soldAt", "2026-09-05T08:00:00",
                "items", List.of(Map.of("cattleId", sold, "actualWeightKg", 310, "pricePerKg", 80_000))), 201);
        write(a, "/sale-transactions/confirm", Map.of("previewId", preview.path("id").asString()), 201);
        write(a, "/cattle-exits", Map.of("cattleId", dead, "exitType", "DEATH", "exitedAt", "2026-09-04T10:00:00",
                "reason", "Died of illness"), 201);
        // Round 2, the morning of 11/09: the lot as it is then.
        weigh(a, stays, "2026-09-11T10:15:00", 320);
        weigh(a, late, "2026-09-11T10:20:00", 256);
        feed(a, lot, 380);
        write(a, "/production-batches/" + lot + "/feed-completeness-confirmations",
                Map.of("from", FROM, "to", TO, "confirmed", true), 201);

        JsonNode fcr = read(a, "/production-batches/" + lot + "/fcr");
        assertThat(fcr.path("reasons")).isEmpty();
        // 20 (stayed) + 10 (sold) + 2 (died) + 6 (joined from intake at 250 kg).
        assertThat(fcr.path("totalGainKg").decimalValue()).isEqualByComparingTo("38");
        assertThat(fcr.path("totalFeedKg").decimalValue()).isEqualByComparingTo("380");
        assertThat(fcr.path("fcr").decimalValue()).isEqualByComparingTo("10");

        JsonNode summary = read(a, "/production-batches/" + lot + "/fattening");
        assertThat(summary.path("fcr").path("fcr").decimalValue()).isEqualByComparingTo("10");
        JsonNode basis = summary.path("fcrBasis");
        assertThat(basis.path("animals").asInt()).isEqualTo(4);
        assertThat(basis.path("joined").asInt()).isEqualTo(1);
        assertThat(basis.path("sold").asInt()).isEqualTo(1);
        assertThat(basis.path("exited").asInt()).isEqualTo(1);
        assertThat(basis.path("movedOut").asInt()).isZero();
        assertThat(basis.path("exitedWithoutWeighing").asInt()).isZero();
        assertThat(basis.path("missingWeights")).isEmpty();
    }

    @Test void anAnimalNotWeighedInTheLastRoundIsNamedAndBlocksTheRatio() throws Exception {
        Actor a = owner();
        UUID lot = lot(a);
        String weighed = cow(a, lot, "2026-01-01", 280), missed = cow(a, lot, "2026-01-01", 290);
        weigh(a, weighed, "2026-09-01T09:30:00", 300);
        weigh(a, missed, "2026-09-01T09:35:00", 300);
        weigh(a, weighed, "2026-09-11T09:30:00", 320);
        // Weighed the day after the round: not the round's weighing.
        weigh(a, missed, "2026-09-12T09:30:00", 321);
        feed(a, lot, 300);
        write(a, "/production-batches/" + lot + "/feed-completeness-confirmations",
                Map.of("from", FROM, "to", TO, "confirmed", true), 201);

        JsonNode fcr = read(a, "/production-batches/" + lot + "/fcr");
        assertThat(fcr.path("fcr").isNull()).isTrue();
        assertThat(fcr.path("totalGainKg").isNull()).isTrue();
        assertThat(fcr.path("reasons").toString()).contains("MISSING_BOUNDARY_WEIGHT").doesNotContain("MEMBERSHIP_CHANGED");
        JsonNode missing = read(a, "/production-batches/" + lot + "/fattening").path("fcrBasis").path("missingWeights");
        assertThat(missing).hasSize(1);
        assertThat(missing.get(0).path("cattleId").asString()).isEqualTo(missed);
        assertThat(missing.get(0).path("side").asString()).isEqualTo("TO");
    }
}
