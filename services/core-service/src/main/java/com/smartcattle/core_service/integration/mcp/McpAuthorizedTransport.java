package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCNotification;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse.JSONRPCError;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import reactor.core.publisher.Mono;
import java.util.List;

/** Decorates the SDK handler only. Negotiation, routing, wire format and protocol errors remain native. */
public final class McpAuthorizedTransport implements McpStatelessServerTransport {
    private final McpStatelessServerTransport delegate;
    private final McpToolAdapter tools;
    private final McpAuditRecorder audit;
    public McpAuthorizedTransport(McpStatelessServerTransport delegate, McpToolAdapter tools, McpAuditRecorder audit) {
        this.delegate = delegate; this.tools = tools; this.audit = audit;
    }
    @Override public void setMcpHandler(McpStatelessServerHandler nativeHandler) {
        delegate.setMcpHandler(new McpStatelessServerHandler() {
            @Override public Mono<JSONRPCResponse> handleRequest(McpTransportContext context, JSONRPCRequest request) {
                return Mono.defer(() -> tools.scoped(context, () -> nativeHandler.handleRequest(context, request)))
                        .map(response -> {
                            if (response.error() != null || !"tools/list".equals(request.method())) return response;
                            if (!(response.result() instanceof ListToolsResult list)) throw new IllegalStateException("Unexpected SDK tool-list result");
                            var visible = tools.visible(context);
                            return JSONRPCResponse.result(response.id(), new ListToolsResult(list.tools().stream()
                                    .filter(tool -> visible.contains(tool.name())).toList(), list.nextCursor(), list.meta()));
                        }).onErrorResume(AppException.class, denied -> Mono.just(JSONRPCResponse.error(request.id(),
                                new JSONRPCError(-32000, "Current MCP access is not permitted"))))
                        .doOnNext(response -> audit.response(context, request, response));
            }
            @Override public Mono<Void> handleNotification(McpTransportContext context, JSONRPCNotification notification) {
                return Mono.defer(() -> tools.scoped(context, () -> nativeHandler.handleNotification(context, notification)));
            }
        });
    }
    @Override public List<String> protocolVersions() { return delegate.protocolVersions(); }
    @Override public Mono<Void> closeGracefully() { return delegate.closeGracefully(); }
}
