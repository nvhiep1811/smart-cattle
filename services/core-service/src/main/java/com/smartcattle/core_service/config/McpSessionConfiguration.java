package com.smartcattle.core_service.config;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.HttpIdentity;
import com.smartcattle.core_service.integration.mcp.McpAuditRecorder;
import com.smartcattle.core_service.integration.mcp.McpBoundSessionTransport;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import com.smartcattle.core_service.integration.mcp.McpCorsPolicy;
import com.smartcattle.core_service.integration.mcp.McpSessionProperties;
import com.smartcattle.core_service.integration.mcp.McpSessionRegistry;
import com.smartcattle.core_service.integration.mcp.McpToolAdapter;
import com.smartcattle.core_service.integration.mcp.McpUiSupport;
import com.smartcattle.core_service.integration.mcp.McpUiProperties;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStreamableServerTransportProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.databind.json.JsonMapper;

/** Explicit alternative to stateless MCP. No second endpoint, business dispatcher or authority engine. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = {"app.mcp.enabled", "app.mcp.session.enabled"}, havingValue = "true")
public class McpSessionConfiguration {
    private static final String VISIBLE = "smartcattle.mcp.session.visible";
    @Bean WebMvcStreamableServerTransportProvider mcpSessionHttpTransport(JsonMapper json, McpOAuthProperties oauth,
            McpSessionProperties properties, McpToolAdapter tools, McpUiSupport ui) {
        var validator = DefaultServerTransportSecurityValidator.builder().allowedOrigins(McpCorsPolicy.origins(oauth))
                .allowedHost(oauth.resource().getRawAuthority()).build();
        return WebMvcStreamableServerTransportProvider.builder().mcpEndpoint("/mcp")
                .jsonMapper(McpServerConfiguration.exactMapper(json)).securityValidator(validator).disallowDelete(false)
                .maxSessions(properties.maxSessions()).sessionIdleTimeout(properties.idleTimeout())
                .keepAliveInterval(properties.idleTimeout().compareTo(Duration.ofSeconds(20)) < 0
                        ? properties.idleTimeout().dividedBy(2) : Duration.ofSeconds(10)).contextExtractor(request -> {
                    var authentication = SecurityContextHolder.getContext().getAuthentication();
                    if (authentication == null || !(authentication.getDetails() instanceof HttpIdentity identity))
                        throw new AppException(ErrorCode.UNAUTHORIZED);
                    var values = new HashMap<String, Object>(Map.of(McpToolAdapter.BINDING, identity.binding(),
                            McpToolAdapter.AUTHORIZED, identity.context(), McpToolAdapter.REQUEST,
                            RequestContextHolder.currentRequestAttributes()));
                    // One fresh projection per request, not one database authorization per listed tool.
                    var context = McpTransportContext.create(Map.copyOf(values));
                    var visible = new HashSet<>(tools.visible(context));
                    if (ui.navigationVisible(context)) visible.add(McpUiSupport.OPEN);
                    values.put(VISIBLE, Set.copyOf(visible));
                    return McpTransportContext.create(Map.copyOf(values));
                }).build();
    }

    @Bean(destroyMethod = "close") McpSyncServer mcpSessionServer(WebMvcStreamableServerTransportProvider transport,
            McpSessionRegistry sessions, McpToolAdapter tools, JsonMapper json, McpAuditRecorder audit,
            McpUiSupport ui, McpUiProperties uiProperties) {
        var mapper = McpServerConfiguration.exactMapper(json);
        var baseTools = tools.specifications(mapper).stream().map(base -> new SyncToolSpecification(base.tool(),
                (exchange, call) -> base.callHandler().apply(exchange.transportContext(), call)));
        var specifications = Stream.concat(baseTools, ui.navigationTool().stream()).map(spec -> new SyncToolSpecification(ui.decorate(spec.tool()), (exchange, call) -> {
            var result = spec.callHandler().apply(exchange, call);
            audit.toolResult(exchange.transportContext(), call.name(), result);
            return result;
        })).toList();
        var capabilities = ServerCapabilities.builder().tools(false);
        if (uiProperties.enabled()) capabilities.resources(false, false).extensions(
                Map.of("io.modelcontextprotocol/ui", Map.of("mimeTypes", List.of(McpUiSupport.MIME))));
        return McpServer.sync(new McpBoundSessionTransport(transport, sessions)).serverInfo("smartcattle", "1")
                .jsonMapper(mapper).capabilities(capabilities.build())
                .requestTimeout(Duration.ofSeconds(10)).immediateExecution(true).strictToolNameValidation(true)
                .instructions("A protocol session grants no rights. Human decisions require SmartCattle login and CSRF.")
                .addToolFilter((context, tool) -> context.get(VISIBLE) instanceof Set<?> visible && visible.contains(tool.name()))
                .tools(specifications).resources(ui.resources()).build();
    }

    @Bean RouterFunction<ServerResponse> mcpSessionRoutes(WebMvcStreamableServerTransportProvider transport, McpSyncServer server) {
        return transport.getRouterFunction();
    }
}
