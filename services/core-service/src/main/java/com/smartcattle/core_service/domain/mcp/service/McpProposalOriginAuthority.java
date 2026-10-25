package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.spi.ProposalOriginAuthority;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import com.smartcattle.core_service.integration.mcp.McpProposalProperties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** MCP kill switches and live operator/client allowlists stay with MCP, including when transport is off. */
@Component @RequiredArgsConstructor
public class McpProposalOriginAuthority implements ProposalOriginAuthority {
    private final ObjectProvider<McpGrantAccessService> access;
    private final ObjectProvider<McpClientRegistry> clients;
    private final ObjectProvider<McpAccessProperties> farms;
    private final ObjectProvider<McpOAuthProperties> oauth;
    private final McpProposalProperties proposals;

    @Override public Origin origin() { return Origin.MCP; }
    @Override public void requireCurrent(RequesterSnapshot requester) {
        if (requester == null || requester.origin() != origin()) throw new AppException(ErrorCode.FORBIDDEN);
        proposals.requireAvailable();
        var registry = clients.getIfAvailable(); var allowed = farms.getIfAvailable();
        if (access.getIfAvailable() == null || registry == null || allowed == null
                || !allowed.allowedFarms().contains(requester.farmId()) || !registry.isRegistered(requester.clientId())
                || !registry.permittedScopes(requester.clientId()).contains("mcp.propose"))
            throw new AppException(ErrorCode.FORBIDDEN);
    }
    @Override public boolean readable(UUID farmId) {
        var allowed = farms.getIfAvailable();
        return proposals.available() && access.getIfAvailable() != null && clients.getIfAvailable() != null
                && allowed != null && allowed.allowedFarms().contains(farmId);
    }
    @Override public Set<String> readableClients() {
        var configured = oauth.getIfAvailable(); var registry = clients.getIfAvailable();
        if (configured == null || registry == null) return Set.of();
        return configured.clients().stream().map(McpOAuthProperties.Client::id)
                .filter(id -> registry.isRegistered(id) && registry.permittedScopes(id).contains("mcp.propose"))
                .collect(Collectors.toUnmodifiableSet());
    }
}
