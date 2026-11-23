package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisRecordRepository;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Runs the pre-assessment seventeen-column writer against the upgraded schema. */
@SpringBootTest(properties="app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisAssessmentRollingUpgradeIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA=new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) {SCHEMA.bind(r);}
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) {SCHEMA.drop(jdbc);}
    @Autowired DiagnosisRecordRepository records;

    @ParameterizedTest @ValueSource(booleans={false,true})
    void oldCoreWriterPreservesNewPreviewSnapshot(boolean oldUpstream) throws Exception {
        if(oldUpstream) when(vision.diagnose(any(),anyString())).thenReturn(new VisionResult(
            RESULT.predictedLabel(),RESULT.confidence(),RESULT.modelVersion(),RESULT.diseaseName(),
            RESULT.description(),RESULT.isHealthy(),RESULT.processingTimeMs(),RESULT.disclaimer()));
        JsonNode first=preview(key());
        UUID id=UUID.fromString(first.path("id").asString());
        oldWriter(id,first.path("result"));
        clearInvocations(vision);
        JsonNode saved=json.valueToTree(records.find(actor.farm(),id).orElseThrow().result().assessment());
        assertThat(saved).isEqualTo(first.at("/result/assessment"));
        assertThat(call(as(get("/diagnoses").param("cattleId",cow.toString()),actor),null,200)
            .at("/data/items/0/result/assessment")).isEqualTo(first.at("/result/assessment"));
        verifyNoInteractions(vision);
    }

    @Test void genuinelyOldPreviewStillCreatesNullAssessmentWithoutBackfill() throws Exception {
        JsonNode first=preview(key());
        UUID id=UUID.fromString(first.path("id").asString());
        jdbc.update("UPDATE diagnosis_previews SET result=result-'assessment' WHERE id=?",id);
        oldWriter(id,first.path("result"));
        assertThat(jdbc.queryForObject("SELECT assessment IS NULL FROM diagnosis_records WHERE id=?",Boolean.class,id)).isTrue();
        assertThat(records.find(actor.farm(),id).orElseThrow().result().assessment().reasonCodes())
            .extracting(Enum::name).containsExactly("LEGACY_NOT_ASSESSED");
    }

    private void oldWriter(UUID id,JsonNode currentResult) throws Exception {
        // Project exactly the eight-field record used at base580c0c6: unknown assessment is discarded.
        OldResult old=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .readValue(json.writeValueAsString(currentResult),OldResult.class);
        String key=jdbc.queryForObject("SELECT replace(image_object_key,'diagnosis-previews/','diagnoses/') FROM diagnosis_previews WHERE farm_id=? AND id=?",String.class,actor.farm(),id);
        jdbc.update("""
            INSERT INTO diagnosis_records(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,
                predicted_label,confidence,model_version,disease_name,description,is_healthy,processing_time_ms,
                disclaimer,analyzed_at,created_at)
            VALUES (?,?,?,?,?,?,'image/png',?,?,?,?,?,?,?,?,now(),now())
            """,id,actor.farm(),cow,id,actor.user(),key,old.predictedLabel().name(),old.confidence(),
            old.modelVersion(),old.diseaseName(),old.description(),old.isHealthy(),old.processingTimeMs(),old.disclaimer());
    }
    private record OldResult(VisionResult.Label predictedLabel,double confidence,String modelVersion,
        String diseaseName,String description,boolean isHealthy,double processingTimeMs,String disclaimer) {}
}
