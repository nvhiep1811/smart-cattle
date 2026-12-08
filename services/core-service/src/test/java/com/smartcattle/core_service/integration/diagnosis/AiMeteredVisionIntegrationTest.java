package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPersistenceService;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionClientException;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Committed real SQL/HTTP fixtures; only Vision and private image storage are external doubles. */
@SpringBootTest(properties = "app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AiMeteredVisionIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1};
    private static final VisionResult RESULT = new VisionResult(VisionResult.Label.LSD, 87.5,
            "test-only", "LSD", "Preliminary image label", false, 12.5, "Not a clinical diagnosis");
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean VisionClient vision;
    @MockitoBean DiagnosisImageStorage storage;
    // Calls real SQL; one test discards its returned acknowledgement after the actual commit.
    @MockitoSpyBean DiagnosisPersistenceService persistence;
    private Actor actor;
    private UUID cattle;
    record Actor(UUID user, UUID farm, String bearer) {}

    @BeforeEach void fixtures() throws Exception {
        actor = owner();
        policy(2, true);
        cattle = newCattle(actor);
        when(vision.diagnose(any(), anyString())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return RESULT;
        });
        when(storage.putTemporary(anyString(), any(), anyString())).thenAnswer(invocation -> uploaded(invocation.getArgument(0)));
    }

    @Test void previewRetryCallsVisionAndUploadsOnce() throws Exception {
        String key = key();
        JsonNode first = preview(actor, cattle, key, PNG, "  lesion  ", 201).path("data");
        assertThat(preview(actor, cattle, key, PNG, "lesion", 201).path("data")).isEqualTo(first);
        assertThat(first.at("/result/confidence").asDouble()).isEqualTo(87.5);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        assertThat(operation(key)).isEqualTo("SUCCEEDED");
        assertThat(rows("diagnosis_previews")).isEqualTo(1);
        assertThat(rows("diagnosis_records")).isZero();
        verify(vision, times(1)).diagnose(any(), anyString());
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
    }

    @Test void invalidMagicBytesOrNoteConsumesNothing() throws Exception {
        preview(actor, cattle, key(), new byte[]{1, 2, 3}, null, 400);
        preview(actor, cattle, key(), PNG, "n".repeat(1001), 400);
        assertThat(counter("reserved")).isZero();
        assertThat(rows("farm_ai_operations")).isZero();
        verifyNoInteractions(vision, storage);
    }

    @Test void uploadIntentAndDispatchAreCommittedBeforePut() throws Exception {
        doAnswer(invocation -> {
            String objectKey = invocation.getArgument(0);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_previews p JOIN farm_ai_operations o ON o.id=p.id "
                    + "WHERE p.farm_id=? AND p.image_object_key=? AND p.storage_state='UPLOADING' AND o.state='DISPATCHED'", Long.class, actor.farm(), objectKey)).isEqualTo(1);
            return uploaded(objectKey);
        }).when(storage).putTemporary(anyString(), any(), anyString());
        preview(actor, cattle, key(), PNG, null, 201);
        assertThat(counter("used")).isEqualTo(1);
    }

    @Test void missingOrMalformedRetryKeyConsumesNothing() throws Exception {
        preview(actor, cattle, null, PNG, null, 400);
        preview(actor, cattle, "not-a-key", PNG, null, 400);
        assertThat(rows("farm_ai_operations")).isZero();
        verifyNoInteractions(vision, storage);
    }

    @Test void changedInputCannotReuseAnOperation() throws Exception {
        String key = key(); preview(actor, cattle, key, PNG, "first", 201);
        assertThat(preview(actor, cattle, key, PNG, "changed", 409).path("code").asString()).isEqualTo("CONFLICT");
        byte[] otherImage = PNG.clone(); otherImage[8] = 2;
        preview(actor, cattle, key, otherImage, "first", 409);
        preview(actor, newCattle(actor), key, PNG, "first", 409);
        assertThat(counter("used")).isEqualTo(1);
        verify(vision, times(1)).diagnose(any(), anyString());
    }

    @Test void exhaustedPoolDeniesNewWorkButReplaysAfterDowngrade() throws Exception {
        policy(1, true);
        String key = key(); JsonNode first = preview(actor, cattle, key, PNG, null, 201).path("data");
        assertThat(preview(actor, cattle, key(), PNG, null, 409).path("code").asString()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED");
        policy(0, false);
        assertThat(preview(actor, cattle, key, PNG, null, 201).path("data")).isEqualTo(first);
        preview(actor, cattle, key(), PNG, null, 403);
        assertThat(counter("used")).isEqualTo(1);
        verify(vision, times(1)).diagnose(any(), anyString());
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
    }

    @Test void zeroQuotaNeverCallsVisionOrStorage() throws Exception {
        policy(0, true);
        assertThat(preview(actor, cattle, key(), PNG, null, 409).path("code").asString()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED");
        assertThat(rows("farm_ai_operations")).isZero();
        verifyNoInteractions(vision, storage);
    }

    @Test void completeProviderFailureReleasesOnceAndDoesNotRedispatch() throws Exception {
        when(vision.diagnose(any(), anyString())).thenThrow(new VisionClientException(
                VisionClientException.Reason.INVALID_RESPONSE, AiFailureEvidence.COMPLETE_NO_RESULT));
        String key = key();
        preview(actor, cattle, key, PNG, null, 503);
        preview(actor, cattle, key, PNG, null, 503);
        assertThat(operation(key)).isEqualTo("FAILED");
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        verify(vision, times(1)).diagnose(any(), anyString()); verifyNoInteractions(storage);
    }

    @Test void uncertainProviderFailureRetainsReservationWithoutRedispatch() throws Exception {
        when(vision.diagnose(any(), anyString())).thenThrow(new VisionClientException(
                VisionClientException.Reason.TIMEOUT, AiFailureEvidence.UNKNOWN));
        String key = key(); preview(actor, cattle, key, PNG, null, 503);
        assertThat(preview(actor, cattle, key, PNG, null, 409).path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
        assertThat(operation(key)).isEqualTo("UNCERTAIN");
        assertThat(counter("reserved")).isEqualTo(1); assertThat(counter("used")).isZero();
        verify(vision, times(1)).diagnose(any(), anyString()); verifyNoInteractions(storage);
    }

    @Test void intentFailureNeverStartsAnUpload() throws Exception {
        jdbc.execute("CREATE FUNCTION owned_vision_intent_failure() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.farm_id='" + actor.farm() + "'::uuid THEN RAISE EXCEPTION 'synthetic failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER owned_vision_intent_failure BEFORE INSERT ON diagnosis_previews FOR EACH ROW EXECUTE FUNCTION owned_vision_intent_failure()");
        String key = key();
        try { preview(actor, cattle, key, PNG, null, 503); }
        finally {
            jdbc.execute("DROP TRIGGER owned_vision_intent_failure ON diagnosis_previews");
            jdbc.execute("DROP FUNCTION owned_vision_intent_failure()");
        }
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        assertThat(operation(key)).isEqualTo("FAILED");
        assertThat(rows("diagnosis_previews")).isZero(); verifyNoInteractions(storage);
    }

    @Test void unknownPutKeepsItsDurableCleanupIntentAndReservation() throws Exception {
        doThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT))
                .when(storage).putTemporary(anyString(), any(), anyString());
        String key = key(); preview(actor, cattle, key, PNG, null, 503);
        preview(actor, cattle, key, PNG, null, 409);
        assertThat(operation(key)).isEqualTo("UNCERTAIN");
        assertThat(rows("diagnosis_previews")).isEqualTo(1);
        assertThat(counter("reserved")).isEqualTo(1); assertThat(counter("used")).isZero();
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
    }

    @Test void lostReadyAcknowledgementNeverQueuesAcceptedImageForDeletion() throws Exception {
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }).when(persistence).finalizeMeteredPreview(any(), any(), any());
        String key = key(); preview(actor, cattle, key, PNG, null, 503);
        assertThat(preview(actor, cattle, key, PNG, null, 201).at("/data/canSave").asBoolean()).isTrue();
        assertThat(operation(key)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT storage_state FROM diagnosis_previews WHERE farm_id=?", String.class, actor.farm())).isEqualTo("READY");
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
    }

    @Test void revocationDuringUploadCannotFinalize() throws Exception {
        doAnswer(invocation -> {
            var uploaded = uploaded(invocation.getArgument(0));
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
            return uploaded;
        }).when(storage).putTemporary(anyString(), any(), anyString());
        preview(actor, cattle, key(), PNG, null, 403);
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT storage_state FROM diagnosis_previews WHERE farm_id=?", String.class, actor.farm())).isNotEqualTo("READY");
    }

    @Test void cattleExitDuringUploadCannotFinalize() throws Exception {
        doAnswer(invocation -> {
            var uploaded = uploaded(invocation.getArgument(0));
            jdbc.update("UPDATE cattle SET status='EXITED' WHERE farm_id=? AND id=?", actor.farm(), cattle);
            return uploaded;
        }).when(storage).putTemporary(anyString(), any(), anyString());
        preview(actor, cattle, key(), PNG, null, 409);
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
    }

    @Test void saveAndHistoryConsumeNoExtraUnit() throws Exception {
        String key = key(); UUID id = UUID.fromString(preview(actor, cattle, key, PNG, null, 201).at("/data/id").asString());
        call(as(post("/diagnoses/{id}/save", id), actor), null, 200);
        call(as(get("/diagnoses"), actor), null, 200);
        JsonNode replay = preview(actor, cattle, key, PNG, null, 201).path("data");
        assertThat(replay.path("id").asString()).isEqualTo(id.toString());
        assertThat(replay.path("canSave").asBoolean()).isFalse();
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
        assertThat(rows("diagnosis_records")).isEqualTo(1);
        verify(vision, times(1)).diagnose(any(), anyString());
    }

    @Test void crossFarmAnimalCannotReachAdmission() throws Exception {
        Actor other = owner();
        preview(other, cattle, key(), PNG, null, 403);
        assertThat(rows("farm_ai_operations")).isZero(); verifyNoInteractions(vision, storage);
    }

    @Test void concurrentRetryDoesNotDispatchWhileFirstInferenceIsInFlight() throws Exception {
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            started.countDown();
            assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
            return RESULT;
        }).when(vision).diagnose(any(), anyString());
        String key = key();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> preview(actor, cattle, key, PNG, null, 201));
            try {
                assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();
                assertThat(preview(actor, cattle, key, PNG, null, 409).path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
                assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isEqualTo(1);
            } finally { release.countDown(); }
            JsonNode accepted = first.get(20, TimeUnit.SECONDS).path("data");
            assertThat(preview(actor, cattle, key, PNG, null, 201).path("data")).isEqualTo(accepted);
        }
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
        verify(vision, times(1)).diagnose(any(), anyString());
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
    }

    @Test void expiredUnsavedResultCannotCauseAnotherInference() throws Exception {
        String key = key(); preview(actor, cattle, key, PNG, null, 201);
        expirePreview();
        assertThat(preview(actor, cattle, key, PNG, null, 409).path("code").asString()).isEqualTo("AI_REQUEST_EXPIRED");
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
        verify(vision, times(1)).diagnose(any(), anyString());
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
    }

    @Test void savedResultRemainsReplayableAfterItsPreviewExpiry() throws Exception {
        String key = key(); UUID id = UUID.fromString(preview(actor, cattle, key, PNG, null, 201).at("/data/id").asString());
        call(as(post("/diagnoses/{id}/save", id), actor), null, 200);
        expirePreview();
        var replay = preview(actor, cattle, key, PNG, null, 201).path("data");
        assertThat(replay.path("id").asString()).isEqualTo(id.toString());
        assertThat(replay.path("canSave").asBoolean()).isFalse();
        assertThat(counter("used")).isEqualTo(1);
        verify(vision, times(1)).diagnose(any(), anyString());
    }

    @Test void revokedActorCannotReplayAnAcceptedResult() throws Exception {
        String key = key(); preview(actor, cattle, key, PNG, null, 201);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        preview(actor, cattle, key, PNG, null, 403);
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
        verify(vision, times(1)).diagnose(any(), anyString());
    }

    @Test void workerCannotReuseOwnersPrivateResultOrMultiplyFarmAllowance() throws Exception {
        policy(1, true);
        String key = key(); preview(actor, cattle, key, PNG, null, 201);
        Actor account = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), actor.farm(), account.user());
        Actor worker = new Actor(account.user(), actor.farm(), account.bearer());
        assertThat(preview(worker, cattle, key, PNG, null, 409).path("code").asString()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED");
        assertThat(counter("used")).isEqualTo(1); assertThat(rows("diagnosis_previews")).isEqualTo(1);
        verify(vision, times(1)).diagnose(any(), anyString());
    }

    @Test void unavailableLedgerBlocksExternalWork() throws Exception {
        jdbc.execute("CREATE FUNCTION owned_vision_admission_failure() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.farm_id='" + actor.farm() + "'::uuid THEN RAISE EXCEPTION 'synthetic failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER owned_vision_admission_failure BEFORE INSERT ON farm_ai_usage_buckets FOR EACH ROW EXECUTE FUNCTION owned_vision_admission_failure()");
        try { preview(actor, cattle, key(), PNG, null, 503); }
        finally {
            jdbc.execute("DROP TRIGGER owned_vision_admission_failure ON farm_ai_usage_buckets");
            jdbc.execute("DROP FUNCTION owned_vision_admission_failure()");
        }
        assertThat(counter("reserved")).isZero(); assertThat(rows("farm_ai_operations")).isZero();
        verifyNoInteractions(vision, storage);
    }

    @Test void definitivePutFailureCanReleaseWithoutErasingItsCleanupIntent() throws Exception {
        doThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.KNOWN_FAILURE))
                .when(storage).putTemporary(anyString(), any(), anyString());
        String key = key(); preview(actor, cattle, key, PNG, null, 503); preview(actor, cattle, key, PNG, null, 503);
        assertThat(operation(key)).isEqualTo("FAILED");
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT storage_state FROM diagnosis_previews WHERE farm_id=?", String.class, actor.farm())).isEqualTo("CLEANUP_PENDING");
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
    }

    @Test void completedStatusContainsOnlySafeReferencesAndNeverCallsExternalPortsAgain() throws Exception {
        UUID id = UUID.fromString(preview(actor, cattle, key(), PNG, "private lesion note", 201).at("/data/id").asString());
        var result = call(as(get("/farms/{farm}/ai-requests/{id}", actor.farm(), id), actor), null, 200).path("data");
        assertThat(result.size()).isEqualTo(7);
        assertThat(result.path("state").asString()).isEqualTo("SUCCEEDED");
        assertThat(result.path("result").size()).isEqualTo(4);
        assertThat(result.at("/result/resourceId").asString()).isEqualTo(id.toString());
        assertThat(result.toString()).doesNotContain("private lesion note", "87.5", "imageObjectKey", "fingerprint", "attemptFence");
        assertThat(counter("used")).isEqualTo(1);
        verify(vision, times(1)).diagnose(any(), anyString());
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
    }

    @Test void expiredUnsavedStatusReturnsExpiredWithoutRefundOrRedispatch() throws Exception {
        UUID id = UUID.fromString(preview(actor, cattle, key(), PNG, null, 201).at("/data/id").asString());
        expirePreview();
        assertThat(call(as(get("/farms/{farm}/ai-requests/{id}", actor.farm(), id), actor), null, 409)
                .path("code").asString()).isEqualTo("AI_REQUEST_EXPIRED");
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        verify(vision, times(1)).diagnose(any(), anyString());
    }

    @Test void savedPreviewStatusRemainsReadableBeyondItsOriginalPreviewTtl() throws Exception {
        UUID id = UUID.fromString(preview(actor, cattle, key(), PNG, null, 201).at("/data/id").asString());
        call(as(post("/diagnoses/{id}/save", id), actor), null, 200);
        expirePreview();
        assertThat(call(as(get("/farms/{farm}/ai-requests/{id}", actor.farm(), id), actor), null, 200)
                .at("/data/result/resourceId").asString()).isEqualTo(id.toString());
        assertThat(counter("used")).isEqualTo(1);
        assertThat(rows("diagnosis_records")).isEqualTo(1);
        verify(vision, times(1)).diagnose(any(), anyString());
    }

    private void expirePreview() {
        jdbc.update("UPDATE diagnosis_previews SET created_at=created_at-INTERVAL '1 hour',expires_at=expires_at-INTERVAL '1 hour',"
                + "next_cleanup_at=expires_at-INTERVAL '1 hour' WHERE farm_id=?", actor.farm());
    }

    private DiagnosisImageStorage.StoredImage uploaded(String key) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_previews WHERE farm_id=? AND image_object_key=? "
                + "AND storage_state='UPLOADING'", Long.class, actor.farm(), key)).isEqualTo(1);
        return new DiagnosisImageStorage.StoredImage(key, "image/png", PNG.length);
    }

    private Actor owner() throws Exception {
        String name = "vision_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode account = call(post("/test/farms").with(request -> { request.setRemoteAddr(name); return request; }),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201).path("data");
        return new Actor(UUID.fromString(account.at("/user/id").asString()),
                UUID.fromString(account.at("/user/memberships/0/farmId").asString()), "Bearer " + account.path("token").asString());
    }

    private UUID newCattle(Actor selected) {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')", id, selected.farm(), "vision-" + id);
            jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) "
                    + "VALUES (?,?,?,'Purchased','2026-01-01',1000,200,'HEALTHY',?)", UUID.randomUUID(), selected.farm(), id, selected.user());
        });
        return id;
    }

    private void policy(long allowance, boolean enabled) {
        EntitlementTestFixtures.setFreeAccountPolicy(jdbc, actor.user(),
                "{\"schemaVersion\":2,\"capabilities\":" + (enabled ? "[\"AI_AGENT\",\"AI_VISION\"]" : "[]")
                        + ",\"limits\":{\"activeCattle\":50,\"workerSeats\":10,\"aiAgentMonthly\":" + (enabled ? 31 : 0)
                        + ",\"aiVisionMonthly\":" + allowance + "}}");
    }

    private JsonNode preview(Actor selected, UUID animal, String key, byte[] bytes, String note, int expected) throws Exception {
        var request = multipart("/diagnoses/preview").file(new MockMultipartFile("image", "skin.png", "image/png", bytes)).param("cattleId", animal.toString());
        if (note != null) request.file(new MockMultipartFile("note", "", "text/plain", note.getBytes(StandardCharsets.UTF_8)));
        if (key != null) request.header("Idempotency-Key", key);
        return call(as(request, selected), null, expected);
    }
    private JsonNode call(AbstractMockHttpServletRequestBuilder<?> request, Object body, int expected) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B request, Actor selected) {
        return request.header("Authorization", selected.bearer()).header("X-Farm-Id", selected.farm())
                .with(servlet -> { servlet.setRemoteAddr("vision-request-" + UUID.randomUUID()); return servlet; });
    }
    private String key() { return YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID(); }
    private long counter(String column) {
        assertThat(column).isIn("used", "reserved");
        return jdbc.queryForObject("SELECT coalesce(sum(" + column + "),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'", Long.class, actor.farm());
    }
    private long rows(String table) {
        assertThat(table).isIn("diagnosis_previews", "diagnosis_records", "farm_ai_operations");
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Long.class, actor.farm());
    }
    private String operation(String key) { return jdbc.queryForObject("SELECT state FROM farm_ai_operations WHERE farm_id=? AND actor_id=? AND request_key=?", String.class, actor.farm(), actor.user(), key); }
}
