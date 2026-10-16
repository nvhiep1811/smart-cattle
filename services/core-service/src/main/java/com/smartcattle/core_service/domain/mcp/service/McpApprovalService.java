package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalExpiredException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/** Separate confirm/execute transactions preserve retryable confirmed state after domain failure/lost acknowledgement. */
@Service @RequiredArgsConstructor @Slf4j
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpApprovalService {
    private final McpProposalService workflow;
    public void approve(Authentication authentication, UUID id) {
        try {
            workflow.confirm(authentication, id);
            workflow.execute(authentication, id);
        } catch (AgentActionProposalExpiredException expired) {
            audit(authentication, id, ErrorCode.CONFLICT, true); throw expired;
        } catch (AppException failure) {
            audit(authentication, id, failure.getErrorCode(), false); throw failure;
        } catch (RuntimeException failure) {
            audit(authentication, id, ErrorCode.INTERNAL_SERVER_ERROR, false); throw failure;
        }
    }
    private void audit(Authentication authentication, UUID id, ErrorCode code, boolean expiry) {
        try { workflow.audit(authentication, id, code, expiry); }
        catch (AppException unavailable) { /* Revoked access or no owned executable proposal: do not disclose or revive it. */ }
        catch (RuntimeException unavailable) { log.warn("MCP approval execution audit unavailable"); }
    }
}
