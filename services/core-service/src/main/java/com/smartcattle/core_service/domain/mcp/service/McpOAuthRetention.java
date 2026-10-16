package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.domain.mcp.repository.McpOAuthProtocolRepository;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Bounded removal of expired native protocol credentials; durable consent/audit is never deleted. */
@Service("mcpOAuthRetention")
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpOAuthRetention implements Runnable {
    private final McpOAuthProtocolRepository protocol;
    private final Clock clock;
    public McpOAuthRetention(McpOAuthProtocolRepository protocol, @Qualifier("mcpUtcClock") Clock clock) { this.protocol = protocol; this.clock = clock; }
    @Override @Transactional
    @Scheduled(initialDelayString = "PT5M", fixedDelayString = "PT30M")
    public void run() {
        protocol.removeExpiredBefore(clock.instant().minus(Duration.ofDays(1)));
    }
}
