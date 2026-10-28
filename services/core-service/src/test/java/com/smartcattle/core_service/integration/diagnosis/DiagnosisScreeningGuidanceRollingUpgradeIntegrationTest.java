package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisRecordRepository;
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
class DiagnosisScreeningGuidanceRollingUpgradeIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired DiagnosisRecordRepository records;

    @Test void oldWriterPreservesNewProofDespiteShadowSearchPath() throws Exception {
        when(vision.diagnose(any(),anyString())).thenReturn(DiagnosisScreeningGuidanceIntegrationTest.guidanceResult());
        UUID id=UUID.fromString(preview(key()).path("id").asString());
        String own=jdbc.queryForObject("SELECT current_schema()",String.class);
        assertThat(own).matches("agent_quota_it_[a-f0-9]{32}");
        String shadow="guidance_shadow_"+UUID.randomUUID().toString().replace("-","");
        jdbc.execute("CREATE SCHEMA "+shadow);
        try {
            jdbc.execute("CREATE TABLE "+shadow+".diagnosis_previews (LIKE "+own+".diagnosis_previews INCLUDING ALL)");
            jdbc.update("INSERT INTO "+shadow+".diagnosis_previews SELECT * FROM "+own+".diagnosis_previews WHERE id=?",id);
            jdbc.update("UPDATE "+shadow+".diagnosis_previews SET result=jsonb_set(result,'{screeningGuidance,policyVersion}','\"wrong-schema\"'::jsonb) WHERE id=?",id);
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("SELECT set_config('search_path',?,true)",String.class,shadow+","+own);
                oldInsert(own,id);
            });
            clearInvocations(vision,storage);
            var result=json.valueToTree(records.find(actor.farm(),id).orElseThrow().result());
            assertThat(result.at("/screeningGuidance/policyVersion").asString()).isEqualTo("screening-guidance-v1");
            assertThatThrownBy(() -> jdbc.update("UPDATE diagnosis_records SET screening_guidance='[]'::jsonb WHERE id=?",id))
                .hasMessageContaining("ck_diagnosis_screening_guidance_object");
            verifyNoInteractions(vision,storage);
        } finally { jdbc.execute("DROP SCHEMA "+shadow+" CASCADE"); }
    }

    @Test void genuinelyOldRecordStaysNullAndReadsLegacy() throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString());
        jdbc.update("UPDATE diagnosis_previews SET result=result-'screeningGuidance' WHERE id=?",id);
        String own=jdbc.queryForObject("SELECT current_schema()",String.class);
        assertThat(own).matches("agent_quota_it_[a-f0-9]{32}");
        oldInsert(own,id);
        assertThat(jdbc.queryForObject("SELECT screening_guidance FROM diagnosis_records WHERE id=?",String.class,id)).isNull();
        var result=json.valueToTree(records.find(actor.farm(),id).orElseThrow().result());
        assertThat(result.at("/screeningGuidance/reasonCodes/0").asString()).isEqualTo("LEGACY_NOT_ASSESSED");
    }

    private void oldInsert(String own,UUID id) {
        jdbc.update("INSERT INTO "+own+".diagnosis_records "
            +"(id,farm_id,cattle_id,preview_id,created_by,image_object_key,media_type,predicted_label,confidence,model_version,disease_name,description,is_healthy,processing_time_ms,disclaimer,analyzed_at,created_at) "
            +"SELECT id,farm_id,cattle_id,id,created_by,image_object_key,media_type,result->>'predictedLabel',(result->>'confidence')::numeric,result->>'modelVersion',result->>'diseaseName',result->>'description',(result->>'isHealthy')::boolean,(result->>'processingTimeMs')::numeric,result->>'disclaimer',now(),now() "
            +"FROM "+own+".diagnosis_previews WHERE id=?",id);
    }
}
