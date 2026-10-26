package com.smartcattle.core_service.integration.retention;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.cattle.service.CommandReceiptRetentionService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CommandReceiptRetentionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired CommandReceiptRetentionService retention;

    @Test void oldReceiptNeverRunsMutationAgainEvenBeforeSchedulerScrubsIt() throws Exception {
        String name = "receipt_" + UUID.randomUUID().toString().replace("-", "");
        var actor = json.readTree(mvc.perform(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("username", name,
                        "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        String token = actor.path("token").asText();
        var farm = UUID.fromString(actor.at("/user/memberships/0/farmId").asText());
        String body = json.writeValueAsString(Map.of("code", "RETENTION", "breed", "Brahman", "sex", "MALE",
                "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        mvc.perform(post("/cattle").header("Authorization", "Bearer " + token).header("X-Farm-Id", farm)
                .header("Idempotency-Key", "old-command").contentType("application/json").content(body)).andExpect(status().isCreated());
        jdbc.update("UPDATE cattle_command_receipts SET created_at=CURRENT_TIMESTAMP-INTERVAL '91 days' WHERE farm_id=?", farm);
        mvc.perform(post("/cattle").header("Authorization", "Bearer " + token).header("X-Farm-Id", farm)
                .header("Idempotency-Key", "old-command").contentType("application/json").content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_REPLAY_EXPIRED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        retention.purgeExpired();
        assertThat(jdbc.queryForObject("SELECT response IS NULL AND response_redacted_at IS NOT NULL FROM cattle_command_receipts WHERE farm_id=?", Boolean.class, farm)).isTrue();
        mvc.perform(post("/cattle").header("Authorization", "Bearer " + token).header("X-Farm-Id", farm)
                .header("Idempotency-Key", "old-command").contentType("application/json").content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_REPLAY_EXPIRED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        // Revocation still wins over both replay and expiry, and does not leak receipt existence.
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?", farm);
        mvc.perform(post("/cattle").header("Authorization", "Bearer " + token).header("X-Farm-Id", farm)
                .header("Idempotency-Key", "old-command").contentType("application/json").content(body))
                .andExpect(status().isForbidden());
    }
}
