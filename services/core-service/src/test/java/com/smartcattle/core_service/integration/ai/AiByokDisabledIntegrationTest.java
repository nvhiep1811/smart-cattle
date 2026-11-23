package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

class AiByokDisabledIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Test void disabledByokCannotFallThroughToLegacyAndUndispatchedQuotaIsSettled() throws Exception {
        jdbc.update("INSERT INTO farm_ai_policies(farm_id,mode,revision,updated_by) VALUES (?,'BYOK',1,?)", actor.farm(), actor.user());
        assertThat(message(key(), "Tư vấn chăm sóc", 503).path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        verifyNoInteractions(planner, drafts, generator);
    }
}
