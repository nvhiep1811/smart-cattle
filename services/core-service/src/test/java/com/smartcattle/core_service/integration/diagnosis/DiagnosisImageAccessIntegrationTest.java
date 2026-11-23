package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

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
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties="app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisImageAccessIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA=new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) {SCHEMA.bind(r);}
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) {SCHEMA.drop(jdbc);}
    @Test void historySuppliesAuthenticatedPathWithoutLeakingObjectKey() throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString());
        var saved=save(id);
        assertThat(saved.path("imagePath").asString()).isEqualTo("/api/v1/diagnoses/"+id+"/image");
        assertThat(saved.toString()).doesNotContain("imageObjectKey","farms/",".r2.");
    }
    @Test void missingOrOtherFarmRecordDeniesBeforeAnyStorageAccess() throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString());save(id);
        clearInvocations(storage,vision);
        mvc.perform(as(get("/diagnoses/{id}/image",id),owner())).andExpect(status().isForbidden());
        mvc.perform(as(get("/diagnoses/{id}/image",UUID.randomUUID()),actor)).andExpect(status().isForbidden());
        mvc.perform(get("/diagnoses/{id}/image",id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/diagnoses/{id}/image",id).header("Authorization",actor.bearer())).andExpect(status().isBadRequest());
        verifyNoInteractions(storage,vision);
    }
}
