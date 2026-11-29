package com.smartcattle.core_service.integration.mcp;

import org.springframework.context.support.StaticMessageSource;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.config.properties.DelegatedProposalProperties;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolReadDispatcher;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.domain.mcp.service.McpProposalService;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import java.net.URI;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

class McpProposalPropertiesTest {
    private final URI locator = URI.create("https://core.example.test/api/v1/approvals/mcp");
    @Test void defaultOffAndEitherIndependentKillSwitchCloseWriteAndApproval() {
        var json = JsonMapper.builder().build(); var catalog = new BusinessToolCatalog(json);
        for (var properties : new McpProposalProperties[]{new McpProposalProperties(false, false, null),
                new McpProposalProperties(true, false, locator), new McpProposalProperties(false, true, locator)}) {
            assertThatThrownBy(properties::requireAvailable).isInstanceOf(AppException.class);
            var adapter = new McpToolAdapter(catalog, mock(BusinessToolReadDispatcher.class), mock(McpGrantAccessService.class), json,
                    mock(McpProposalService.class), properties, mock(TenantAccessPolicy.class), mock(DelegatedProposalProperties.class),
                    mock(TenantContext.class), new StaticMessageSource());
            assertThat(adapter.specifications(new JacksonMcpJsonMapper(json)).stream().map(spec -> spec.tool().name()))
                    .noneMatch(name -> name.contains("propose") || name.startsWith("proposal_"));
        }
    }
    @Test void enabledWorkflowRequiresTrustedHttpsLocatorWithoutCredentialsQueryFragmentOrForeignPath() {
        assertThatThrownBy(() -> new McpProposalProperties(true, true, null)).isInstanceOf(IllegalArgumentException.class);
        for (String value : new String[]{"http://core.example.test/approvals/mcp", "https://user:secret@core.example.test/approvals/mcp",
                "https://core.example.test/approvals/mcp?token=secret", "https://core.example.test/approvals/mcp#credential",
                "https://core.example.test/elsewhere", "https://core.example.test/api/v1/../approvals/mcp"})
            assertThatThrownBy(() -> new McpProposalProperties(true, true, URI.create(value))).isInstanceOf(IllegalArgumentException.class);
        assertThat(new McpProposalProperties(true, true, locator).available()).isTrue();
    }
}
