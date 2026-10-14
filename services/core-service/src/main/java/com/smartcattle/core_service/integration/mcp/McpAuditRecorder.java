package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import io.micrometer.core.instrument.MeterRegistry;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Closed operation/tool names; identity-only audit. Never logs client metadata, arguments or result/error bodies. */
@Component @Slf4j
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpAuditRecorder {
    private final Set<String> knownTools;
    private final MeterRegistry metrics;
    public McpAuditRecorder(BusinessToolCatalog catalog, MeterRegistry metrics) {
        this.knownTools = Stream.concat(Stream.concat(catalog.readDefinitions().stream(), catalog.writeDefinitions().stream())
                .map(Definition::name), Stream.of("proposal.get_status")).collect(Collectors.toUnmodifiableSet());
        this.metrics = metrics;
    }
    public void response(McpTransportContext transport, JSONRPCRequest request, JSONRPCResponse response) {
        String operation = switch (request.method()) {
            case "initialize" -> "initialize"; case "tools/list" -> "list"; case "tools/call" -> "call"; default -> "other";
        };
        String tool = "none";
        if ("call".equals(operation)) {
            Object requested = request.params() instanceof Map<?, ?> parameters ? parameters.get("name") : null;
            tool = requested instanceof String name && knownTools.contains(name) ? name : "unknown";
        }
        String outcome = response.error() != null || response.result() instanceof CallToolResult result && Boolean.TRUE.equals(result.isError()) ? "rejected" : "completed";
        metrics.counter("mcp.protocol.requests", "operation", operation, "tool", tool, "outcome", outcome).increment();
        if (transport.get(McpToolAdapter.AUTHORIZED) instanceof Context context)
            log.info("MCP operation={} tool={} client={} actor={} farm={} outcome={}", operation, tool, context.clientId(), context.actorId(), context.farmId(), outcome);
    }
}
