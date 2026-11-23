package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;

class AiByokPreDispatchQuotaIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @MockitoSpyBean AiInvocationCoordinator coordinator;
    @ParameterizedTest @ValueSource(strings = {"messages", "action-drafts"})
    void deniedBeforeFirstProviderReleasesQuotaAndReplayIsTerminal(String route) throws Exception {
        doThrow(new AppException(ErrorCode.CONFLICT)).when(coordinator).requireCurrent(any(AiInvocationContext.class), isNull());
        String key = key();
        submit(route, key, "Chăm sóc đàn", 409);
        verifyNoInteractions(planner, drafts, generator);
        assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        assertThat(submit(route, key, "Chăm sóc đàn", 409).path("code").asString()).isEqualTo("CONFLICT");
        verifyNoInteractions(planner, drafts, generator);
    }
}
