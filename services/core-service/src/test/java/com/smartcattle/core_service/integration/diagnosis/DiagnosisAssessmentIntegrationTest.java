package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.integration.ai.VisionClient;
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

@SpringBootTest(properties="app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisAssessmentIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) { SCHEMA.bind(r); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void warningCanBeSavedAndReplayedWithoutSecondDispatchOrCharge() throws Exception {
        String key=key(); var first=preview(key);
        assertThat(first.path("canSave").asBoolean()).isTrue();
        assertThat(first.at("/result/assessment/status").asString()).isEqualTo("NEEDS_REVIEW");
        UUID id=UUID.fromString(first.path("id").asString());
        var saved=save(id);
        assertThat(saved.at("/result/assessment")).isEqualTo(first.at("/result/assessment"));
        assertThat(save(id).path("result")).isEqualTo(saved.path("result"));
        assertThat(preview(key).at("/result/assessment")).isEqualTo(first.at("/result/assessment"));
        assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'",Long.class,actor.farm())).isEqualTo(1);
        verify(vision,times(1)).diagnose(any(),anyString());
    }
    @Test void historyRemainsSameAfterPolicyChange() throws Exception {
        var first=preview(key()); UUID id=UUID.fromString(first.path("id").asString()); save(id);
        when(vision.diagnose(any(),anyString())).thenThrow(new IllegalStateException("must not re-evaluate"));
        var history=call(as(get("/diagnoses").param("cattleId",cow.toString()),actor),null,200);
        assertThat(history.at("/data/items/0/result/assessment")).isEqualTo(first.at("/result/assessment"));
        assertThat(save(id).at("/result/assessment")).isEqualTo(first.at("/result/assessment"));
    }
    @Test void legacyHistoryNeedsNoVisionCall() throws Exception {
        var first=preview(key()); UUID id=UUID.fromString(first.path("id").asString());
        jdbc.update("UPDATE diagnosis_previews SET result=result-'assessment' WHERE id=?",id);
        clearInvocations(vision);
        assertThat(save(id).at("/result/assessment/status").asString()).isEqualTo("NOT_ASSESSED");
        var history=call(as(get("/diagnoses"),actor),null,200);
        assertThat(history.at("/data/items/0/result/assessment/reasonCodes/0").asString()).isEqualTo("LEGACY_NOT_ASSESSED");
        verifyNoInteractions(vision);
    }
}
