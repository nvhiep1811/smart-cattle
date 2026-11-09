package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.integration.diagnosis.DiagnosisAssessmentTestFixture.Actor;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.VisionClientException;
import com.smartcattle.core_service.integration.ai.VisionInputAssessment;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

@SpringBootTest(properties="app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisInputGateIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) { SCHEMA.bind(r); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @ParameterizedTest @ValueSource(strings={"IMAGE_OUT_OF_SCOPE","IMAGE_SCOPE_UNCERTAIN"})
    void semanticRejectionReplaysTerminalErrorWithoutUploadOrQuota(String reason) throws Exception {
        when(vision.diagnose(any(),anyString())).thenThrow(new VisionClientException(
            VisionClientException.Reason.valueOf(reason),AiFailureEvidence.COMPLETE_NO_RESULT));
        String key = key();
        for(int i=0;i<2;i++) {
            JsonNode response = call(as(multipart("/diagnoses/preview")
                .file(new MockMultipartFile("image","skin.png","image/png",PNG))
                .param("cattleId",cow.toString()).header("Idempotency-Key",key),actor),null,422);
            assertThat(response.path("code").asString()).isEqualTo(reason);
            assertThat(response.path("data").isNull()).isTrue();
        }
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT state FROM farm_ai_operations WHERE farm_id=? AND request_key=?",
            String.class,actor.farm(),key)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_previews WHERE farm_id=?",Long.class,actor.farm())).isZero();
        verify(vision,times(1)).diagnose(any(),anyString()); verifyNoInteractions(storage);
    }

    @Test void timeoutKeepsReservationAndDoesNotDispatchOnReplay() throws Exception {
        when(vision.diagnose(any(),anyString())).thenThrow(new VisionClientException(
            VisionClientException.Reason.TIMEOUT,AiFailureEvidence.UNKNOWN));
        String key = key();
        for(int expected:new int[]{503,409}) {
            call(as(multipart("/diagnoses/preview").file(new MockMultipartFile("image","skin.png","image/png",PNG))
                .param("cattleId",cow.toString()).header("Idempotency-Key",key),actor),null,expected);
        }
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT state FROM farm_ai_operations WHERE farm_id=? AND request_key=?",
            String.class,actor.farm(),key)).isEqualTo("UNCERTAIN");
        verify(vision,times(1)).diagnose(any(),anyString()); verifyNoInteractions(storage);
    }

    @Test void concurrentSameKeyDoesNotDispatchOrReleaseTwice() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        when(vision.diagnose(any(),anyString())).thenAnswer(i -> {
            entered.countDown();
            assertThat(release.await(10,TimeUnit.SECONDS)).isTrue();
            throw new VisionClientException(VisionClientException.Reason.IMAGE_SCOPE_UNCERTAIN,
                AiFailureEvidence.COMPLETE_NO_RESULT);
        });
        String key = key();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> rejectedPreview(key,422));
            try {
                assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
                rejectedPreview(key,409);
            } finally { release.countDown(); }
            assertThat(first.get(10,TimeUnit.SECONDS).path("code").asString()).isEqualTo("IMAGE_SCOPE_UNCERTAIN");
            rejectedPreview(key,422);
        } finally { release.countDown(); }
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        verify(vision,times(1)).diagnose(any(),anyString()); verifyNoInteractions(storage);
    }

    private JsonNode rejectedPreview(String key,int status) throws Exception {
        return call(as(multipart("/diagnoses/preview")
            .file(new MockMultipartFile("image","skin.png","image/png",PNG))
            .param("cattleId",cow.toString()).header("Idempotency-Key",key),actor),null,status);
    }

    @Test void scopeSnapshotSurvivesSaveReplayAndHistoryWhileWarningsRemainSoft() throws Exception {
        when(vision.diagnose(any(),anyString())).thenReturn(acceptedResult());
        String key=key(); JsonNode first=preview(key);
        assertThat(first.path("canSave").asBoolean()).isTrue();
        assertThat(first.at("/result/assessment/status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(first.at("/result/inputAssessment/status").asString()).isEqualTo("ACCEPTED");
        UUID id=UUID.fromString(first.path("id").asString());
        assertThat(save(id).at("/result/inputAssessment")).isEqualTo(first.at("/result/inputAssessment"));
        assertThat(preview(key).at("/result/inputAssessment")).isEqualTo(first.at("/result/inputAssessment"));
        assertThat(call(as(get("/diagnoses"),actor),null,200).at("/data/items/0/result/inputAssessment"))
            .isEqualTo(first.at("/result/inputAssessment"));
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
        verify(vision,times(1)).diagnose(any(),anyString());
    }

    @Test void legacyHistoryIsUncheckedAndTenantOrRevocationCannotReadIt() throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString()); save(id);
        assertThat(call(as(get("/diagnoses"),actor),null,200)
            .at("/data/items/0/result/inputAssessment/status").asString()).isEqualTo("NOT_CHECKED");
        clearInvocations(vision,storage);
        Actor other=owner();
        call(as(get("/diagnoses/{id}/image",id),other),null,403);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",actor.farm(),actor.user());
        call(as(get("/diagnoses"),actor),null,403);
        verifyNoInteractions(vision,storage);
    }

    static VisionResult acceptedResult() {
        return new VisionResult(RESULT.predictedLabel(),RESULT.confidence(),RESULT.modelVersion(),
            RESULT.diseaseName(),RESULT.description(),RESULT.isHealthy(),RESULT.processingTimeMs(),
            RESULT.disclaimer(),RESULT.assessment(),new VisionInputAssessment(VisionInputAssessment.Status.ACCEPTED,"gate-v1","policy-v1"));
    }

    private long counter(String column) {
        assertThat(column).isIn("used","reserved");
        return jdbc.queryForObject("SELECT coalesce(sum("+column+"),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'",Long.class,actor.farm());
    }
}
