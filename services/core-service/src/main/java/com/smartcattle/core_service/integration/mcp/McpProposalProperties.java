package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.mcp.proposals")
public record McpProposalProperties(boolean writeEnabled, boolean approvalEnabled, URI approvalBaseUrl) {
    public McpProposalProperties {
        if (approvalBaseUrl != null && (!"https".equals(approvalBaseUrl.getScheme()) || approvalBaseUrl.getHost() == null
                || approvalBaseUrl.getUserInfo() != null || approvalBaseUrl.getQuery() != null || approvalBaseUrl.getFragment() != null
                || approvalBaseUrl.getRawPath() == null || !approvalBaseUrl.getRawPath().matches("(?:/api/v1)?/approvals/mcp")))
            throw new IllegalArgumentException("MCP approval base must be a configured HTTPS /approvals/mcp locator");
        if ((writeEnabled || approvalEnabled) && approvalBaseUrl == null)
            throw new IllegalArgumentException("Enabled MCP proposals require an HTTPS approval base");
    }
    public boolean available() { return writeEnabled && approvalEnabled; }
    public void requireAvailable() {
        if (!available()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "MCP proposals and human approval are disabled");
    }
    @Override public String toString() { return "McpProposalProperties[REDACTED]"; }
}
