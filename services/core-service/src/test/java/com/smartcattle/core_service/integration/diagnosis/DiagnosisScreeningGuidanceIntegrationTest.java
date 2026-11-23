package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartcattle.core_service.integration.ai.VisionResult;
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
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties="app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisScreeningGuidanceIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    static VisionResult guidanceResult() throws Exception {
        var mapper = new ObjectMapper();
        ObjectNode tree = mapper.valueToTree(RESULT);
        var guidance = mapper.readTree("""
            {"policyVersion":"screening-guidance-v1",
             "reasonCodes":["INPUT_SCOPE_NOT_VERIFIED","RESULT_REQUIRES_REVIEW","OTHER_DISEASES_NOT_EXCLUDED"],
             "recommendedActions":["PROVIDE_CONTEXT_PHOTO","CONSULT_VETERINARIAN"]}
            """);
        // JSON boundary exercises the same record codec that reads stored previews.
        tree.set("screeningGuidance",guidance);
        return mapper.treeToValue(tree,VisionResult.class);
    }

    @Test void warningSaveReplayHistoryPreserveAdviceAndChargeOnce() throws Exception {
        when(vision.diagnose(any(),anyString())).thenReturn(guidanceResult());
        String key=key(); var first=preview(key);
        assertThat(first.path("canSave").asBoolean()).isTrue();
        var guidance=first.at("/result/screeningGuidance");
        assertThat(guidance.path("policyVersion").asString()).isEqualTo("screening-guidance-v1");
        UUID id=UUID.fromString(first.path("id").asString());
        assertThat(save(id).at("/result/screeningGuidance")).isEqualTo(guidance);
        assertThat(preview(key).at("/result/screeningGuidance")).isEqualTo(guidance);
        assertThat(save(id).at("/result/screeningGuidance")).isEqualTo(guidance);
        assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'",Long.class,actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT coalesce(sum(reserved),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'",Long.class,actor.farm())).isZero();
        verify(vision,times(1)).diagnose(any(),anyString());
        verify(storage,times(1)).putTemporary(anyString(),any(),anyString());
        clearInvocations(vision,storage);
        when(vision.diagnose(any(),anyString())).thenThrow(new IllegalStateException("policy changed; no dispatch allowed"));
        var history=call(as(get("/diagnoses"),actor),null,200);
        assertThat(history.at("/data/items/0/result/screeningGuidance")).isEqualTo(guidance);
        assertThat(save(id).at("/result/screeningGuidance")).isEqualTo(guidance);
        verifyNoInteractions(vision,storage);
    }

    @Test void legacyAndCrossFarmReadNeverInventGuidanceOrDispatch() throws Exception {
        var first=preview(key()); UUID id=UUID.fromString(first.path("id").asString());
        jdbc.update("UPDATE diagnosis_previews SET result=result-'screeningGuidance' WHERE id=?",id);
        clearInvocations(vision,storage);
        var saved=save(id);
        assertThat(saved.at("/result/screeningGuidance/reasonCodes/0").asString()).isEqualTo("LEGACY_NOT_ASSESSED");
        assertThat(saved.at("/result/screeningGuidance/policyVersion").isNull()).isTrue();
        verifyNoInteractions(vision);
        verify(storage,times(1)).promoteTemporary(anyString(),anyString());
        // Saving as the legitimate owner promotes the image; isolate the subsequent cross-farm denial.
        clearInvocations(storage);
        var other=owner();
        assertThat(call(as(get("/diagnoses"),other),null,200).at("/data/items").size()).isZero();
        call(as(post("/diagnoses/{id}/save",id),other),null,403);
        verifyNoInteractions(vision,storage);
    }
}
