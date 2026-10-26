package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalAuthorization;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Only the MCP adapter accepts a verified protocol binding; the snapshot is not a bearer credential. */
@Component @RequiredArgsConstructor
public class McpProposalRequester {
    private final ObjectProvider<McpGrantAccessService> access;
    private final DelegatedProposalAuthorization authorization;

    public RequesterSnapshot require(VerifiedToken token) {
        var authorizer = access.getIfAvailable();
        if (authorizer == null || token == null || !token.scopes().contains("mcp.propose"))
            throw new AppException(ErrorCode.FORBIDDEN);
        var context = authorizer.authorize(token).context();
        return authorization.requireClientRequester(context, token.userTokenVersion(), token.grantId());
    }
}
