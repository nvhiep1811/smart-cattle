package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.integration.ai.VisionResult;
import jakarta.servlet.MultipartConfigElement;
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
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@SpringBootTest(properties="app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisSaveSnapshotIntegrationTest extends DiagnosisAssessmentTestFixture {
    @Autowired MultipartConfigElement multipartConfig;
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) { SCHEMA.bind(r); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void servletParserAllowsSupportedDiagnosisImagesWithMultipartOverhead() {
        assertThat(multipartConfig.getMaxFileSize()).isGreaterThanOrEqualTo(10L*1024*1024);
        assertThat(multipartConfig.getMaxRequestSize()).isGreaterThan(multipartConfig.getMaxFileSize());
    }

    @Test void firstSaveReturnsExactlyThePersistedSnapshotUsedByReplayAndHistory() throws Exception {
        when(vision.diagnose(any(),anyString())).thenReturn(new VisionResult(VisionResult.Label.HEALTHY,
            79.991234567, "fixture-model", "HEALTHY", "Preliminary image label", true,
            10.123456789, "Not a clinical diagnosis", WARNING));
        UUID id=UUID.fromString(preview(key()).path("id").asString());
        var first=save(id);
        assertThat(save(id)).isEqualTo(first);
        var history=call(as(get("/diagnoses").param("cattleId",cow.toString()),actor),null,200);
        assertThat(history.at("/data/items/0")).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_records WHERE preview_id=?",Long.class,id)).isEqualTo(1L);
    }
}
