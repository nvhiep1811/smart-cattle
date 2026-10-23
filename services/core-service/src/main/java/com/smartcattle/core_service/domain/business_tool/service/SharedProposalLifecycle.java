package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.domain.business_tool.api.HumanProposalDecisions;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import com.smartcattle.core_service.domain.business_tool.api.ProposalSnapshot;
import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Caller owns source-specific authorization, transaction and row locks; no Agent/inference policy here. */
@Component @RequiredArgsConstructor
public class SharedProposalLifecycle implements HumanProposalDecisions {
    private final ProposalRepository proposals;
    private final BusinessActionRegistry registry;

    public void confirm(ProposalSnapshot row, UUID actor, Runnable policy) {
        if ("CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus())) return;
        requirePending(row);
        if (row.expired()) { expirePending(row, actor); throw new ProposalExpiredException(); }
        registry.validateStored(row, actor);
        policy.run();
        if (!proposals.trySetDecisionStatus(row.id(), "CONFIRMED_PENDING_EXECUTION")) {
            expirePending(row, actor); throw new ProposalExpiredException();
        }
        proposals.appendEvent(row.id(), actor, "CONFIRM");
    }
    public void reject(ProposalSnapshot row, UUID actor) {
        if ("REJECTED".equals(row.confirmationStatus())) return;
        requirePending(row);
        if (row.expired()) { expirePending(row, actor); throw new ProposalExpiredException(); }
        if (!proposals.trySetDecisionStatus(row.id(), "REJECTED")) {
            expirePending(row, actor); throw new ProposalExpiredException();
        }
        proposals.appendEvent(row.id(), actor, "REJECT");
    }
    public void execute(ProposalSnapshot row, UUID actor, Runnable executionPolicy, Runnable commitPolicy) {
        if ("SUCCEEDED".equals(row.executionStatus())) return;
        if (!"CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus()))
            throw new AppException(ErrorCode.CONFLICT, "Proposal is not confirmed for execution");
        if (row.expired() || "EXPIRED".equals(row.executionStatus())) throw new ProposalExpiredException();
        var action = registry.validateStored(row, actor);
        executionPolicy.run();
        var created = registry.execute(row.farmId(), row.id(), action);
        if (!proposals.markSucceeded(row.id(), created.resourceId())) throw new ProposalExpiredException();
        proposals.appendEvent(row.id(), actor, "EXEC_OK");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                commitPolicy.run();
                proposals.requireUnexpiredSuccess(row.id());
            }
        });
    }
    public void recordExpiry(ProposalSnapshot row, UUID actor) {
        if (executable(row) && proposals.markExecutionExpired(row.id())) proposals.appendEvent(row.id(), actor, "EXEC_EXPIRE");
    }
    public void recordFailure(ProposalSnapshot row, UUID actor, ErrorCode code) {
        if (executable(row) && !row.expired()) proposals.appendFailureEvent(row.id(), actor, code);
    }
    private boolean executable(ProposalSnapshot row) {
        return "CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus()) && "NOT_EXECUTED".equals(row.executionStatus());
    }
    private void requirePending(ProposalSnapshot row) {
        if (!"PENDING".equals(row.confirmationStatus())) throw new AppException(ErrorCode.CONFLICT, "Proposal decision conflicts with current state");
    }
    private void expirePending(ProposalSnapshot row, UUID actor) {
        proposals.setStatus(row.id(), "EXPIRED"); proposals.appendEvent(row.id(), actor, "EXPIRE");
    }
}
