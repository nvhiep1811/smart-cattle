package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos.DiagnosisRecordResponse;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPersistenceService;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisRecordRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.integration.ai.VisionResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.flyway.default-schema=phase1e_preview_verify",
    "spring.jpa.properties.hibernate.default_schema=phase1e_preview_verify",
    "spring.datasource.hikari.schema=phase1e_preview_verify"})
@AutoConfigureMockMvc
class DiagnosisPersistenceIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-09-12T00:00:00Z");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired DiagnosisPreviewRepository previews;
    @Autowired DiagnosisRecordRepository records;
    @Autowired DiagnosisPersistenceService persistence;
    @Autowired PlatformTransactionManager transactions;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @MockitoBean(name = "aiUsageClock") Clock clock;
    private final List<Owner> owners = new ArrayList<>();

    @BeforeEach void fixtureClock() {
        when(clock.instant()).thenReturn(NOW.plusSeconds(2));
    }

    private record Owner(UUID farm, UUID user, UUID cattle, String token) { }

    private Owner owner() throws Exception {
        String name = "history_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode account = json.readTree(mvc.perform(post("/test/farms").with(r -> {
                r.setRemoteAddr(name); return r;
            }).contentType("application/json").content(json.writeValueAsString(Map.of(
                "username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID farm = UUID.fromString(account.at("/user/memberships/0/farmId").asText());
        UUID user = UUID.fromString(account.at("/user/id").asText());
        String token = account.path("token").asText();
        JsonNode cattle = json.readTree(mvc.perform(post("/cattle").header("Authorization", "Bearer " + token)
                .header("X-Farm-Id", farm).header("Idempotency-Key", UUID.randomUUID())
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                    "code", name, "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                    "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                    "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        Owner owner = new Owner(farm, user, UUID.fromString(cattle.path("id").asText()), token);
        owners.add(owner);
        return owner;
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("phase1e_preview_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Owner owner : owners) {
                jdbc.update("delete from diagnosis_image_cleanup_tasks where object_key like ?",
                    "farms/" + owner.farm() + "/%");
                for (String table : List.of("diagnosis_records", "diagnosis_previews", "expense_records",
                    "operations_audit_logs", "cattle_batch_memberships", "cattle_audit_logs", "cattle_command_receipts",
                    "cattle_intake_records", "cattle", "farm_subscriptions", "farm_memberships")) {
                    jdbc.update("delete from " + table + " where farm_id=?", owner.farm());
                }
                jdbc.update("delete from sync_change_logs where farm_id=?", owner.farm());
                jdbc.update("delete from sync_farm_counters where farm_id=?", owner.farm());
                jdbc.update("delete from farms where id=?", owner.farm());
                jdbc.update("delete from users where id=?", owner.user());
            }
        });
    }

    @Test
    void finalSavePersistsHistoryAndPreviewTransitionTogether() throws Exception {
        Owner owner = owner();
        UUID previewId = UUID.randomUUID();
        String digest = "c".repeat(64);
        String temporaryKey = "farms/" + owner.farm() + "/diagnosis-previews/" + previewId + "/" + digest + ".png";
        var pending = DiagnosisPreview.createWithKey(previewId, owner.farm(), owner.cattle(), owner.user(), result(), digest,
            "image/png", temporaryKey, null, NOW, Duration.ofMinutes(15));
        previews.insert(pending);
        var reserved = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW.plusSeconds(1), Duration.ofSeconds(30));
        assertThat(previews.compareAndSet(pending, reserved)).isTrue();
        String permanentKey = "farms/" + owner.farm() + "/diagnoses/" + previewId + "/" + digest + ".png";

        var response = finalizeAsOwner(owner, previewId, reserved.attemptToken(),
            permanentKey, NOW.plusSeconds(2));

        assertThat(response.id()).isEqualTo(previewId);
        assertThat(response.result()).isEqualTo(result());
        assertThat(records.find(owner.farm(), previewId)).isPresent();
        assertThat(jdbc.queryForObject("select count(*) from diagnosis_image_cleanup_tasks where object_key=?",
            Integer.class, temporaryKey)).isEqualTo(1);
        assertThat(previews.find(owner.farm(), owner.user(), previewId).orElseThrow().state())
            .isEqualTo(DiagnosisPreview.State.SAVED);
        assertThat(jdbc.queryForObject("select count(*) from health_records where farm_id=?", Integer.class, owner.farm()))
            .isZero();
        mvc.perform(get("/diagnoses").header("Authorization", "Bearer " + owner.token())
                .header("X-Farm-Id", owner.farm()).param("cattleId", owner.cattle().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].previewId").value(previewId.toString()));
    }

    @Test
    void diagnosisOnlyCattleCannotBeDeletedOrLoseIntakeAndHistory() throws Exception {
        Owner owner = owner();
        UUID previewId = UUID.randomUUID();
        String digest = "e".repeat(64);
        String temporaryKey = "farms/" + owner.farm() + "/diagnosis-previews/" + previewId + "/" + digest + ".png";
        var pending = DiagnosisPreview.createWithKey(previewId, owner.farm(), owner.cattle(), owner.user(), result(), digest,
            "image/png", temporaryKey, null, NOW, Duration.ofMinutes(15));
        previews.insert(pending);
        var reserved = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW.plusSeconds(1), Duration.ofSeconds(30));
        assertThat(previews.compareAndSet(pending, reserved)).isTrue();
        finalizeAsOwner(owner, previewId, reserved.attemptToken(),
            "farms/" + owner.farm() + "/diagnoses/" + previewId + "/" + digest + ".png", NOW.plusSeconds(2));
        assertThat(records.find(owner.farm(), previewId)).isPresent();
        // No health, care, vaccination or growth record: the saved diagnosis alone must protect the cattle.
        for (String table : List.of("health_records", "treatment_records", "care_records", "vaccination_records", "growth_records")) {
            assertThat(jdbc.queryForObject("select count(*) from " + table + " where farm_id=? and cattle_id=?",
                Integer.class, owner.farm(), owner.cattle())).isZero();
        }
        Long changesBefore = jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Long.class, owner.farm());
        String deleteKey = UUID.randomUUID().toString();
        mvc.perform(delete("/cattle/{id}", owner.cattle()).header("Authorization", "Bearer " + owner.token())
                .header("X-Farm-Id", owner.farm()).header("Idempotency-Key", deleteKey))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONFLICT"));

        assertThat(jdbc.queryForObject("select deleted_at is null and status='ACTIVE' from cattle where farm_id=? and id=?",
            Boolean.class, owner.farm(), owner.cattle())).isTrue();
        assertThat(jdbc.queryForObject("select entry_date::text from cattle_intake_records where farm_id=? and cattle_id=?",
            String.class, owner.farm(), owner.cattle())).isEqualTo("2026-01-01");
        assertThat(jdbc.queryForObject("select status from expense_records where farm_id=? and cattle_id=? and source_type='INTAKE'",
            String.class, owner.farm(), owner.cattle())).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and command_key=?",
            Integer.class, owner.farm(), deleteKey)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Long.class, owner.farm()))
            .isEqualTo(changesBefore);
        mvc.perform(get("/cattle/{id}", owner.cattle()).header("Authorization", "Bearer " + owner.token()).header("X-Farm-Id", owner.farm()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(owner.cattle().toString()));
        mvc.perform(get("/diagnoses").header("Authorization", "Bearer " + owner.token())
                .header("X-Farm-Id", owner.farm()).param("cattleId", owner.cattle().toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].previewId").value(previewId.toString()));
    }

    @Test
    void rollingBackFinalSaveAlsoRollsBackTemporaryImageCleanupIntent() throws Exception {
        Owner owner = owner();
        UUID previewId = UUID.randomUUID();
        String digest = "d".repeat(64);
        String temporaryKey = "farms/" + owner.farm() + "/diagnosis-previews/" + previewId + "/" + digest + ".png";
        var pending = DiagnosisPreview.createWithKey(previewId, owner.farm(), owner.cattle(), owner.user(), result(), digest,
            "image/png", temporaryKey, null, NOW, Duration.ofMinutes(15));
        previews.insert(pending);
        var reserved = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW.plusSeconds(1), Duration.ofSeconds(30));
        assertThat(previews.compareAndSet(pending, reserved)).isTrue();
        String permanentKey = "farms/" + owner.farm() + "/diagnoses/" + previewId + "/" + digest + ".png";

        new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
            finalizeAsOwner(owner, previewId, reserved.attemptToken(),
                permanentKey, NOW.plusSeconds(2));
            transaction.setRollbackOnly();
        });

        assertThat(records.find(owner.farm(), previewId)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from diagnosis_image_cleanup_tasks where object_key=?",
            Integer.class, temporaryKey)).isZero();
        assertThat(previews.find(owner.farm(), owner.user(), previewId).orElseThrow().state())
            .isEqualTo(DiagnosisPreview.State.SAVING);
    }

    private DiagnosisRecordResponse finalizeAsOwner(Owner owner, UUID preview, UUID attempt, String key, Instant at) {
        var previous = SecurityContextHolder.getContext();
        var claims = jwt.getClaimsFromToken(owner.token());
        var identity = new AuthenticationOrigin(owner.user(), claims.get("ver", Number.class).longValue(),
                claims.get("auth_origin_generation", Number.class).longValue());
        var authentication = UsernamePasswordAuthenticationToken.authenticated(users.findById(owner.user()).orElseThrow(), null, List.of());
        authentication.setDetails(identity);
        var context = SecurityContextHolder.createEmptyContext(); context.setAuthentication(authentication);
        try {
            SecurityContextHolder.setContext(context);
            return persistence.finalizeSave(owner.farm(), owner.user(), preview, attempt, key, at);
        } finally { SecurityContextHolder.setContext(previous); }
    }

    private static VisionResult result() {
        return new VisionResult(VisionResult.Label.HEALTHY, 99.1, "test-model", "HEALTHY",
            "No supported skin abnormality label", true, 8.2, "Not a clinical diagnosis");
    }
}
