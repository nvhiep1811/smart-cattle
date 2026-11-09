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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisMembershipSessionIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void membershipSessionRevocationDuringStoragePromotionPreventsFinalHistoryWrite() throws Exception {
        UUID id = UUID.fromString(preview(key()).path("id").asString());
        doAnswer(call -> {
            jdbc.update("""
                    UPDATE farm_memberships m SET required_after_authentication_generation=u.authentication_generation
                    FROM users u WHERE m.farm_id=? AND m.user_id=? AND u.id=m.user_id
                    """, actor.farm(), actor.user());
            return null;
        }).when(storage).promoteTemporary(anyString(), anyString());
        var response = mvc.perform(as(post("/diagnoses/{id}/save", id), actor)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_records WHERE id=?", Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT state FROM diagnosis_previews WHERE id=?", String.class, id)).isEqualTo("SAVING");
        assertThat(jdbc.queryForObject("SELECT token_version FROM users WHERE id=?", Long.class, actor.user())).isZero();
    }
}
