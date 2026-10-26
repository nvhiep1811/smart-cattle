package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.dto.McpProposalDtos.Response;
import com.smartcattle.core_service.domain.mcp.service.McpProposalService;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ElicitUrlRequest;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.Resource;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestAttributes;
import tools.jackson.databind.json.JsonMapper;

/** Optional navigation/view adapter. Has no confirmation, execution, rejection or credential input. */
@Component
@ConditionalOnProperty(name = {"app.mcp.enabled", "app.mcp.session.enabled"}, havingValue = "true")
public final class McpUiSupport {
    public static final String URI = "ui://smartcattle/proposal.html";
    public static final String MIME = "text/html;profile=mcp-app";
    public static final String OPEN = "proposal.open_approval";
    private static final Map<String, Object> RESOURCE_META = Map.of("ui", Map.of("prefersBorder", true,
            "csp", Map.of("connectDomains", List.of(), "resourceDomains", List.of()), "permissions", Map.of()));
    private final McpUiProperties properties;
    private final McpProposalProperties proposalProperties;
    private final McpToolAdapter tools;
    private final McpProposalService proposals;
    private final McpSessionRegistry sessions;
    private final JsonMapper json;
    private final Set<String> previewTools;
    private final List<String> approvalPrefixes;
    private final String html;
    private final Semaphore popups = new Semaphore(4);
    private final SecureRandom random = new SecureRandom();

    public McpUiSupport(McpUiProperties properties, McpProposalProperties proposalProperties, McpToolAdapter tools,
            McpProposalService proposals, JsonMapper json, BusinessToolCatalog catalog, McpSessionRegistry sessions,
            HumanApprovalSessionPolicy human) throws IOException {
        this.properties = properties; this.proposalProperties = proposalProperties; this.tools = tools;
        this.proposals = proposals; this.json = json; this.sessions = sessions;
        var names = catalog.writeDefinitions().stream().map(definition -> definition.name()).collect(Collectors.toSet());
        names.add("proposal.get_status"); this.previewTools = Set.copyOf(names);
        this.approvalPrefixes = proposalProperties.approvalBaseUrl() == null ? List.of() : List.of(
                proposalProperties.approvalBaseUrl() + "/", human.origin() + "/api/v1/approvals/delegated/");
        if (properties.enabled()) {
            String page = new ClassPathResource("mcp/proposal-view.html").getContentAsString(StandardCharsets.UTF_8);
            String script = new ClassPathResource("mcp/proposal-view.js").getContentAsString(StandardCharsets.UTF_8);
            String config = json.writeValueAsString(Map.of("approvalPrefixes", approvalPrefixes)).replace("<", "\\u003c");
            this.html = page.replace("__CONFIG__", config).replace("__SCRIPT__", script);
            if (html.getBytes(StandardCharsets.UTF_8).length > 32768) throw new IllegalArgumentException("MCP view exceeds resource budget");
        } else this.html = "";
    }

    public boolean navigationVisible(McpTransportContext context) {
        return properties.urlNavigationEnabled() && proposalProperties.available()
                && context.get(McpToolAdapter.BINDING) instanceof VerifiedToken token && token.scopes().contains("mcp.propose");
    }
    public Tool decorate(Tool tool) {
        if (!properties.enabled() || !previewTools.contains(tool.name())) return tool;
        var meta = new HashMap<String, Object>(); if (tool.meta() != null) meta.putAll(tool.meta());
        meta.put("ui", Map.of("resourceUri", URI));
        return Tool.builder().name(tool.name()).title(tool.title()).description(tool.description()).inputSchema(tool.inputSchema())
                .outputSchema(tool.outputSchema()).annotations(tool.annotations()).icons(tool.icons()).meta(Map.copyOf(meta)).build();
    }
    public List<SyncResourceSpecification> resources() {
        if (!properties.enabled()) return List.of();
        var resource = Resource.builder().uri(URI).name("SmartCattle proposal preview").mimeType(MIME).meta(RESOURCE_META).build();
        return List.of(new SyncResourceSpecification(resource, (exchange, request) -> tools.scoped(exchange.transportContext(), () -> {
            if (!URI.equals(request.uri())) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
            byte[] nonce = new byte[24]; random.nextBytes(nonce);
            String body = html.replace("__NONCE__", Base64.getEncoder().encodeToString(nonce));
            return new ReadResourceResult(List.of(new TextResourceContents(URI, MIME, body, RESOURCE_META)));
        })));
    }
    public List<SyncToolSpecification> navigationTool() {
        if (!properties.urlNavigationEnabled() || !proposalProperties.available()) return List.of();
        Tool tool = Tool.builder().name(OPEN).description("Open your canonical SmartCattle approval link; client responses never approve or execute")
                .inputSchema(Map.of("type", "object", "additionalProperties", false, "required", List.of("proposalId"),
                        "properties", Map.of("proposalId", Map.of("type", "string", "format", "uuid"))))
                .annotations(ToolAnnotations.builder().readOnlyHint(true).destructiveHint(false).idempotentHint(false).openWorldHint(false).build()).build();
        return List.of(new SyncToolSpecification(tool, (exchange, call) -> navigate(exchange, call.arguments())));
    }
    private CallToolResult navigate(McpSyncServerExchange exchange, Map<String, Object> arguments) {
        try {
            var context = exchange.transportContext();
            if (!navigationVisible(context)) throw new AppException(ErrorCode.FORBIDDEN);
            if (arguments == null || !arguments.keySet().equals(Set.of("proposalId"))
                    || !(arguments.get("proposalId") instanceof String id) || !UUID.fromString(id).toString().equals(id))
                throw new AppException(ErrorCode.INVALID_INPUT);
            var token = (VerifiedToken) context.get(McpToolAdapter.BINDING);
            Response response = tools.scoped(context, () -> proposals.status(token, json.valueToTree(arguments)));
            if (approvalPrefixes.stream().noneMatch(prefix -> (prefix + response.proposalId()).equals(response.approvalUrl())))
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            // The transactional status call and business-tool permit have both ended before any popup wait.
            String outcome = "Use the approval link in your browser; no business decision was made.";
            var capabilities = exchange.getClientCapabilities();
            boolean url = capabilities != null && capabilities.elicitation() != null && capabilities.elicitation().url() != null;
            if (url && !response.executed() && "PENDING".equals(response.status()) && popups.tryAcquire()) {
                try {
                    if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Popup cannot hold a transaction");
                    if (!(context.get(McpToolAdapter.REQUEST) instanceof RequestAttributes request))
                        throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
                    sessions.parkNavigation(request);
                    exchange.createElicitation(new ElicitUrlRequest("Review this proposal in SmartCattle. This response is navigation only.",
                            response.approvalUrl(), UUID.randomUUID().toString(), null));
                    outcome = "Navigation returned; check SmartCattle status. Client Accept/Cancel is not approval.";
                } catch (RuntimeException unavailableOrCancelled) {
                    outcome = "Navigation unavailable or timed out; use the approval link. No decision was made.";
                } finally { popups.release(); }
            }
            return CallToolResult.builder().isError(false).structuredContent(json.convertValue(response, Map.class)).addTextContent(outcome).build();
        } catch (AppException denied) { return failed(denied.getErrorCode()); }
        catch (IllegalArgumentException malformed) { return failed(ErrorCode.INVALID_INPUT); }
        catch (RuntimeException unavailable) { return failed(ErrorCode.SERVICE_UNAVAILABLE); }
    }
    private CallToolResult failed(ErrorCode code) {
        return CallToolResult.builder().isError(true).structuredContent(Map.of("code", code.getCode())).addTextContent(code.getDefaultMessage()).build();
    }
}
