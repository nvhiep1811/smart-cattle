package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalExpiredException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/** Confirmation survives a failed domain transaction; retries stay bound to the original approving Owner. */
@Service @RequiredArgsConstructor @Slf4j
public class DelegatedApprovalFacade {
    private final DelegatedApprovalService workflow;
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
    private void audit(Authentication authentication, UUID id, ErrorCode code, boolean expired) {
        try { workflow.audit(authentication, id, code, expired); }
        catch (AppException denied) { /* A revoked identity cannot revive or discover a proposal through failure audit. */ }
        catch (RuntimeException unavailable) { log.warn("Delegated approval execution audit unavailable"); }
    }
}
