package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisRecordRepository;
import com.smartcattle.core_service.integration.ai.VisionInputAssessment;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(properties="app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisInputGateRollingUpgradeIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) { SCHEMA.bind(r); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired DiagnosisRecordRepository records;

    @Test void triggerUsesItsTableSchemaRatherThanSearchPath() throws Exception {
        when(vision.diagnose(any(),anyString())).thenReturn(DiagnosisInputGateIntegrationTest.acceptedResult());
        UUID id=UUID.fromString(preview(key()).path("id").asString());
        String own=jdbc.queryForObject("SELECT current_schema()",String.class);
        assertThat(own).matches("agent_quota_it_[a-f0-9]{32}");
        String shadow="scope_shadow_"+UUID.randomUUID().toString().replace("-","");
        jdbc.execute("CREATE SCHEMA "+shadow);
        try {
            jdbc.execute("CREATE TABLE "+shadow+".diagnosis_previews (LIKE "+own+".diagnosis_previews INCLUDING ALL)");
            jdbc.update("INSERT INTO "+shadow+".diagnosis_previews SELECT * FROM "+own+".diagnosis_previews WHERE id=?",id);
            jdbc.update("UPDATE "+shadow+".diagnosis_previews SET result=jsonb_set(result,'{inputAssessment,gatePolicyVersion}','\"wrong-schema\"'::jsonb) WHERE id=?",id);
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("SELECT set_config('search_path',?,true)",String.class,shadow+","+own);
                jdbc.update("INSERT INTO "+own+".diagnosis_records "
                    +"(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,predicted_label,confidence,model_version,disease_name,description,is_healthy,processing_time_ms,disclaimer,analyzed_at,created_at) "
                    +"SELECT id,farm_id,cattle_id,id,created_by,image_object_key,media_type,result->>'predictedLabel',(result->>'confidence')::numeric,result->>'modelVersion',result->>'diseaseName',result->>'description',(result->>'isHealthy')::boolean,(result->>'processingTimeMs')::numeric,result->>'disclaimer',now(),now() "
                    +"FROM "+own+".diagnosis_previews WHERE id=?",id);
            });
            assertThat(records.find(actor.farm(),id).orElseThrow().result().inputAssessment().gatePolicyVersion()).isEqualTo("policy-v1");
        } finally { jdbc.execute("DROP SCHEMA "+shadow+" CASCADE"); }
    }

    @Test void genuinelyLegacySnapshotRemainsNullInDatabase() throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString());
        jdbc.update("UPDATE diagnosis_previews SET result=result-'inputAssessment' WHERE id=?",id);
        save(id);
        // New writer explicitly records NOT_CHECKED; old history NULL must also decode safely.
        jdbc.update("UPDATE diagnosis_records SET input_assessment=NULL WHERE id=?",id);
        assertThat(records.find(actor.farm(),id).orElseThrow().result().inputAssessment()).isEqualTo(VisionInputAssessment.notChecked());
        verifyNoInteractionsAfterClear();
    }

    private void verifyNoInteractionsAfterClear() { clearInvocations(vision,storage); records.list(actor.farm(),cow,0,10); verifyNoInteractions(vision,storage); }

    @Test void oldWriterPreservesNewPreviewScopeAndDoesNotReanalyse() throws Exception {
        var accepted=DiagnosisInputGateIntegrationTest.acceptedResult();
        when(vision.diagnose(any(),anyString())).thenReturn(accepted);
        UUID id=UUID.fromString(preview(key()).path("id").asString());
        String objectKey=jdbc.queryForObject("SELECT image_object_key FROM diagnosis_previews WHERE farm_id=? AND id=?",String.class,actor.farm(),id);
        // The old writer deliberately omits both assessment columns.
        jdbc.update("""
            INSERT INTO diagnosis_records(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,
                predicted_label,confidence,model_version,disease_name,description,is_healthy,processing_time_ms,
                disclaimer,analyzed_at,created_at)
            VALUES (?,?,?,?,?,?,'image/png',?,?,?,?,?,?,?,?,now(),now())
            """,id,actor.farm(),cow,id,actor.user(),objectKey,accepted.predictedLabel().name(),accepted.confidence(),
            accepted.modelVersion(),accepted.diseaseName(),accepted.description(),accepted.isHealthy(),accepted.processingTimeMs(),accepted.disclaimer());
        clearInvocations(vision,storage);
        var history=records.find(actor.farm(),id).orElseThrow().result();
        assertThat(history.inputAssessment().status()).isEqualTo(VisionInputAssessment.Status.ACCEPTED);
        assertThat(history.inputAssessment().gatePolicyVersion()).isEqualTo("policy-v1");
        assertThat(history.assessment()).isEqualTo(accepted.assessment());
        assertThatThrownBy(() -> jdbc.update("UPDATE diagnosis_records SET input_assessment='[]'::jsonb WHERE id=?",id))
            .hasMessageContaining("ck_diagnosis_input_assessment_object");
        verifyNoInteractions(vision,storage);
    }
}
