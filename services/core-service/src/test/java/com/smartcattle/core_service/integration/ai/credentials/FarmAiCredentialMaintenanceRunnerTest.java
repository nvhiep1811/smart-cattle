package com.smartcattle.core_service.integration.ai.credentials;

import com.smartcattle.core_service.domain.ai_settings.service.FarmAiCredentialRewrapService;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.RewrapSummary;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FarmAiCredentialMaintenanceRunnerTest {
    @Test void offNeverAccessesCredentialStorage() throws Exception {
        var service = mock(FarmAiCredentialRewrapService.class);
        new FarmAiCredentialMaintenanceRunner(new FarmAiCredentialProperties(), service, new MockEnvironment())
                .run(new DefaultApplicationArguments());
        verifyNoInteractions(service);
    }
    @Test void rewrapRejectsInferenceEnabledStartupBeforeAccessingStorage() {
        var properties = new FarmAiCredentialProperties(); properties.setMaintenance(FarmAiCredentialProperties.Maintenance.REWRAP);
        var service = mock(FarmAiCredentialRewrapService.class);
        assertThatThrownBy(() -> new FarmAiCredentialMaintenanceRunner(properties, service,
                new MockEnvironment().withProperty("app.ai.gateway.enabled", "true")).run(new DefaultApplicationArguments()))
                .hasMessage("Credential maintenance requires Gateway disabled");
        verifyNoInteractions(service);
    }
    @Test void operatorMaintenanceRunsOneBoundedBatch() throws Exception {
        var properties = new FarmAiCredentialProperties(); properties.setMaintenance(FarmAiCredentialProperties.Maintenance.REWRAP);
        var service = mock(FarmAiCredentialRewrapService.class); when(service.rewrapBatch(200)).thenReturn(new RewrapSummary(200, 200, 0));
        new FarmAiCredentialMaintenanceRunner(properties, service, new MockEnvironment()).run(new DefaultApplicationArguments());
        verify(service, times(1)).rewrapBatch(200); verifyNoMoreInteractions(service);
    }
}
