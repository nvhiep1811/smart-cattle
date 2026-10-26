package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.domain.business_tool.spi.HumanApprovalSessionConstraint;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import java.net.URI;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpHumanApprovalSessionConstraint implements HumanApprovalSessionConstraint {
    private final McpOAuthProperties oauth;

    @Override public Duration maximumTtl() { return oauth.browserSessionTtl(); }
    @Override public URI requiredOrigin() { return oauth.issuer(); }
}
