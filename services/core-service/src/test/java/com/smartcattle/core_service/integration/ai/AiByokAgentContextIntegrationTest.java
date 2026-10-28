package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiByokAgentContextIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired FarmAiCredentialProperties properties;
    @Test void sameSnapshotReachesBothPortsAndReplayNeverCreatesNewInvocation() throws Exception {
        List<AiInvocationContext> captured = new ArrayList<>();
        when(planner.plan(any(AiInvocationContext.class), anyString(), anyList())).thenAnswer(call -> { captured.add(call.getArgument(0)); return advice(); });
        when(generator.generate(any(AiInvocationContext.class), any(AdviceRequest.class))).thenAnswer(call -> {
            captured.add(call.getArgument(0)); throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.NO_DISPATCH);
        });
        String key = key(); var first = message(key, "Tư vấn chăm sóc", 201).path("data");
        assertThat(captured).hasSize(2); assertThat(captured.get(1)).isSameAs(captured.get(0));
        assertThat(captured.getFirst().farmId()).isEqualTo(actor.farm());
        assertThat(captured.getFirst().actorId()).isEqualTo(actor.user());
        assertThat(message(key, "Tư vấn chăm sóc", 201).path("data")).isEqualTo(first);
        assertThat(captured).hasSize(2); assertThat(counter("used")).isEqualTo(1);
    }
    @Test void changedPolicyBetweenIntentAndAdviceIsNotSwallowedByGroundedFallback() throws Exception {
        when(planner.plan(any(AiInvocationContext.class), anyString(), anyList())).thenAnswer(call -> {
            jdbc.update("INSERT INTO farm_ai_policies(farm_id,mode,revision,updated_by) VALUES (?,'PLATFORM',1,?)", actor.farm(), actor.user());
            return advice();
        });
        assertThat(message(key(), "Tư vấn chăm sóc", 409).path("code").asString()).isEqualTo("CONFLICT");
        verifyNoInteractions(generator);
    }
    @Test void maintenanceBlocksEvenLegacyPlatformInference() throws Exception {
        properties.setMaintenance(FarmAiCredentialProperties.Maintenance.REWRAP);
        try {
            message(key(), "Tư vấn chăm sóc", 503); verifyNoInteractions(planner, drafts, generator);
            assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        } finally { properties.setMaintenance(FarmAiCredentialProperties.Maintenance.NONE); }
    }
}
