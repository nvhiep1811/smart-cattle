package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@SpringBootTest(properties = "app.subscription.entitlements.mode=OFF")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisLifecycleAdmissionIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void previouslyAdmittedPreviewMayFinishButNewClinicalAnnotationNeedsCurrentRights() throws Exception {
        UUID id = UUID.fromString(preview(key()).path("id").asString());
        var formula = jdbc.queryForMap("SELECT formula::text AS formula,formula_revision FROM service_plans WHERE is_default");
        jdbc.update("DELETE FROM owner_plan_terms WHERE owner_user_id=?", actor.user());
        jdbc.update("UPDATE service_plans SET formula=NULL,formula_revision=0 WHERE is_default");
        // A valid admitted preview may finish within its original actor/state/TTL boundary.
        assertThat(save(id).path("id").asString()).isEqualTo(id.toString());
        String location = "{\"side\":\"LEFT\",\"region\":\"FLANK\",\"x\":0.3214,\"y\":0.6546}";
        var denied = mvc.perform(as(put("/diagnoses/{id}/location", id), actor)
                .contentType("application/json").content(location)).andReturn().getResponse();
        assertThat(denied.getStatus()).isEqualTo(503);
        assertThat(json.readTree(denied.getContentAsString()).path("code").asString()).isEqualTo("SUBSCRIPTION_POLICY_UNAVAILABLE");
        assertThat(jdbc.queryForObject("SELECT located_at IS NULL FROM diagnosis_records WHERE id=?", Boolean.class, id)).isTrue();

        jdbc.update("UPDATE service_plans SET formula=?::jsonb,formula_revision=? WHERE is_default",
                formula.get("formula"), formula.get("formula_revision"));
        var allowed = mvc.perform(as(put("/diagnoses/{id}/location", id), actor)
                .contentType("application/json").content(location)).andReturn().getResponse();
        assertThat(allowed.getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT body_x::text||','||body_y::text FROM diagnosis_records WHERE id=?", String.class, id))
                .isEqualTo("0.321,0.655");
    }
}
