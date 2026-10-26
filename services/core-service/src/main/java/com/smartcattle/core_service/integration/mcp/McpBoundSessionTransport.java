package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.HttpIdentity;
import io.modelcontextprotocol.spec.McpStreamableServerSession.McpStreamableServerSessionInit;
import io.modelcontextprotocol.spec.McpStreamableServerSession.Factory;
import io.modelcontextprotocol.spec.McpStreamableServerTransportProvider;
import java.util.List;
import org.springframework.security.core.context.SecurityContextHolder;
import reactor.core.publisher.Mono;

/** Public session-factory decoration only; wire parsing, request IDs and negotiation stay in the SDK. */
public final class McpBoundSessionTransport implements McpStreamableServerTransportProvider {
    private final McpStreamableServerTransportProvider delegate;
    private final McpSessionRegistry sessions;
    public McpBoundSessionTransport(McpStreamableServerTransportProvider delegate, McpSessionRegistry sessions) {
        this.delegate = delegate; this.sessions = sessions;
    }
    @Override public void setSessionFactory(Factory factory) {
        delegate.setSessionFactory(initialize -> {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !(authentication.getDetails() instanceof HttpIdentity identity))
                throw new AppException(ErrorCode.UNAUTHORIZED);
            var initialized = factory.startSession(initialize);
            sessions.register(initialized.session(), identity);
            return new McpStreamableServerSessionInit(initialized.session(), initialized.initResult()
                    .doOnError(failure -> sessions.discard(initialized.session().getId()))
                    .doOnCancel(() -> sessions.discard(initialized.session().getId())));
        });
    }
    @Override public List<String> protocolVersions() { return delegate.protocolVersions(); }
    @Override public Mono<Void> notifyClients(String method, Object params) { return delegate.notifyClients(method, params); }
    @Override public Mono<Void> notifyClient(String id, String method, Object params) { return delegate.notifyClient(id, method, params); }
    @Override public Mono<Void> closeGracefully() { sessions.close(); return delegate.closeGracefully(); }
}
