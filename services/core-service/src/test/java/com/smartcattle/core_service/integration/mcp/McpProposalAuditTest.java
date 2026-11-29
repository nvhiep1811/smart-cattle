package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

class McpProposalAuditTest {
    @Test void proposalStatusUsesClosedAuditToolNameAndUntrustedNamesCannotBecomeMetricLabels() {
        var metrics = new SimpleMeterRegistry();
        try {
            var audit = new McpAuditRecorder(new BusinessToolCatalog(JsonMapper.builder().build()), metrics);
            var response = JSONRPCResponse.result(1, CallToolResult.builder().isError(false).build());
            audit.response(McpTransportContext.EMPTY, new JSONRPCRequest("2.0", "tools/call", 1,
                    Map.of("name", "proposal_get_status", "arguments", Map.of("PRIVATE_FIELD", "PRIVATE_VALUE"))), response);
            assertThat(metrics.find("mcp.protocol.requests").tag("tool", "proposal_get_status").counter()).isNotNull();
            assertThat(metrics.get("mcp.protocol.requests").tag("tool", "proposal_get_status").counter().count()).isEqualTo(1);
            audit.response(McpTransportContext.EMPTY, new JSONRPCRequest("2.0", "tools/call", 1,
                    Map.of("name", "PRIVATE_UNTRUSTED_TOOL_NAME")), response);
            assertThat(metrics.get("mcp.protocol.requests").tag("tool", "unknown").counter().count()).isEqualTo(1);
            assertThat(metrics.find("mcp.protocol.requests").tag("tool", "PRIVATE_UNTRUSTED_TOOL_NAME").counter()).isNull();
        } finally { metrics.close(); }
    }
}
