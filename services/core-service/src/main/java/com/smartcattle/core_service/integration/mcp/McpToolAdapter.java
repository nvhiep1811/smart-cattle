package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolReadDispatcher;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.domain.mcp.service.McpProposalService;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.config.properties.DelegatedProposalProperties;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/** Closed business adapter. Writes create proposals only; no provider, confirmation or execution exports. */
@Component @RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpToolAdapter {
    public static final String BINDING = "smartcattle.mcp.binding";
    public static final String REQUEST = "smartcattle.mcp.request-context";
    public static final String AUTHORIZED = "smartcattle.mcp.authorized-context";
    private final BusinessToolCatalog catalog;
    private final BusinessToolReadDispatcher reads;
    private final McpGrantAccessService access;
    private final JsonMapper json;
    private final McpProposalService proposals;
    private final McpProposalProperties properties;
    private final TenantAccessPolicy tenant;
    private final DelegatedProposalProperties delegated;
    private final TenantContext selected;
    private final Semaphore inFlight = new Semaphore(8);

    public List<SyncToolSpecification> specifications(McpJsonMapper mapper) {
        var tools = new ArrayList<>(catalog.readDefinitions().stream().map(definition -> {
            Tool tool = Tool.builder(definition.name(), mapper, definition.inputSchema()).description(definition.description())
                    .annotations(ToolAnnotations.builder()
                            .readOnlyHint(true).destructiveHint(false).idempotentHint(true).openWorldHint(false).build()).build();
            return new SyncToolSpecification(tool, (context, call) -> read(context, call.name(), call.arguments()));
        }).toList());
        if (properties.available()) {
            for (var definition : catalog.writeDefinitions()) {
                Tool tool = Tool.builder(definition.name(), mapper, definition.inputSchema()).description(definition.description())
                        .annotations(ToolAnnotations.builder()
                                .readOnlyHint(false).destructiveHint(false).idempotentHint(true).openWorldHint(false).build()).build();
                tools.add(new SyncToolSpecification(tool, (context, call) -> proposal(context, call.name(), call.arguments())));
            }
            Tool status = Tool.builder("proposal.get_status", mapper, "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"proposalId\":{\"type\":\"string\",\"format\":\"uuid\"}},\"required\":[\"proposalId\"]}")
                    .description("Read your client-scoped proposal status; never approves or executes")
                    .annotations(ToolAnnotations.builder().readOnlyHint(true).destructiveHint(false).idempotentHint(true).openWorldHint(false).build()).build();
            tools.add(new SyncToolSpecification(status, (context, call) -> proposal(context, call.name(), call.arguments())));
        }
        return List.copyOf(tools);
    }
    public Set<String> visible(McpTransportContext context) {
        return scoped(context, () -> {
            var binding = binding(context);
            var authorized = access.authorize(binding);
            var visible = new HashSet<String>();
            if (binding.scopes().contains("mcp.read")) reads.list(authorized.context()).forEach(definition -> visible.add(definition.name()));
            if (properties.available() && binding.scopes().contains("mcp.propose")) {
                var role = tenant.require(authorized.context().farmId(), false).getFarmRole();
                boolean owner = role == FarmRole.FARM_OWNER;
                boolean requester = role == FarmRole.FIELD_WORKER && delegated.creationEnabled();
                catalog.writeDefinitions().stream().filter(definition -> !definition.ownerOnly() || owner
                        || requester && catalog.supportsOwnerApproval(definition.name()))
                        .forEach(definition -> visible.add(definition.name()));
                visible.add("proposal.get_status");
            }
            return Set.copyOf(visible);
        });
    }
    public <T> T scoped(McpTransportContext context, Supplier<T> operation) {
        var authorized = access.authorize(binding(context));
        if (!(context.get(REQUEST) instanceof RequestAttributes request)) throw new AppException(ErrorCode.UNAUTHORIZED);
        var previousSecurity = SecurityContextHolder.getContext();
        var previousRequest = RequestContextHolder.getRequestAttributes();
        try {
            RequestContextHolder.setRequestAttributes(request);
            var previousFarm = selected.getFarmId(); var previousMembership = selected.getMembershipId(); var previousRole = selected.getRole();
            try {
                var security = SecurityContextHolder.createEmptyContext();
                var authentication = UsernamePasswordAuthenticationToken.authenticated(authorized.actor(), null, List.of());
                authentication.setDetails(authorized.authenticationOrigin());
                security.setAuthentication(authentication);
                SecurityContextHolder.setContext(security);
                return operation.get();
            } finally { selected.select(previousFarm, previousMembership, previousRole); }
        } finally {
            SecurityContextHolder.setContext(previousSecurity);
            if (previousRequest == null) RequestContextHolder.resetRequestAttributes();
            else RequestContextHolder.setRequestAttributes(previousRequest);
        }
    }
    private VerifiedToken binding(McpTransportContext context) {
        if (context == null || !(context.get(BINDING) instanceof VerifiedToken binding)) throw new AppException(ErrorCode.UNAUTHORIZED);
        return binding;
    }
    private CallToolResult read(McpTransportContext context, String name, Map<String, Object> arguments) {
        if (!inFlight.tryAcquire()) return failure(ErrorCode.SERVICE_UNAVAILABLE);
        try {
            return scoped(context, () -> {
                var authorized = access.authorize(binding(context));
                var result = reads.read(authorized.context(), name, json.valueToTree(arguments == null ? Map.of() : arguments));
                byte[] serialized = json.writeValueAsBytes(result);
                if (serialized.length > 131072) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
                return CallToolResult.builder().isError(false).structuredContent(json.readValue(serialized, Map.class))
                        .addTextContent(result.reply()).build();
            });
        } catch (AppException denied) { return failure(denied.getErrorCode()); }
        catch (RuntimeException failure) { return failure(ErrorCode.SERVICE_UNAVAILABLE); }
        finally { inFlight.release(); } // Keep physical capacity until work actually exits, including late failures.
    }
    private CallToolResult failure(ErrorCode code) {
        return CallToolResult.builder().isError(true).structuredContent(Map.of("code", code.getCode()))
                .addTextContent(code.getDefaultMessage()).build();
    }
    private CallToolResult proposal(McpTransportContext context, String name, Map<String, Object> arguments) {
        if (!inFlight.tryAcquire()) return failure(ErrorCode.SERVICE_UNAVAILABLE);
        try {
            return scoped(context, () -> {
                var body = json.valueToTree(arguments == null ? Map.of() : arguments);
                var result = "proposal.get_status".equals(name) ? proposals.status(binding(context), body) : proposals.propose(binding(context), name, body);
                return CallToolResult.builder().isError(false).structuredContent(json.convertValue(result, Map.class))
                        .addTextContent("Proposal status: " + result.status() + "; executed=" + result.executed()).build();
            });
        } catch (AppException denied) { return failure(denied.getErrorCode()); }
        catch (RuntimeException unavailable) { return failure(ErrorCode.SERVICE_UNAVAILABLE); }
        finally { inFlight.release(); }
    }
}
