package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Connection;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpConnectionService {
    private final McpBrowserSessionPolicy browser;
    private final McpGrantRepository grants;
    private final Clock clock;
    public McpConnectionService(McpBrowserSessionPolicy browser, McpGrantRepository grants,
                                @Qualifier("mcpUtcClock") Clock clock) {
        this.browser = browser; this.grants = grants; this.clock = clock;
    }
    public record ConnectionPage(List<Connection> connections, Instant asOf) { }

    @Transactional(readOnly = true) public ConnectionPage list(Authentication authentication) {
        var stored = grants.connections(browser.require(authentication).getId());
        return new ConnectionPage(stored, clock.instant());
    }
    @Transactional public void revoke(Authentication authentication, UUID id) {
        UUID actor = browser.require(authentication).getId();
        var grant = grants.find(id).filter(value -> value.userId().equals(actor))
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
        grants.revoke(grant.id(), actor, clock.instant()); // Repeating the same human decision is safe.
    }
}
