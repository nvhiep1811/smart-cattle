package com.smartcattle.core_service.domain.business_tool.dto;

import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts;

import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts.Kind;
import com.smartcattle.core_service.domain.business_tool.api.ProposalSnapshot;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Server-issued authority snapshots are internal; only View is an API projection. */
public final class DelegatedProposalDtos {
    private DelegatedProposalDtos() { }
    public enum ApprovalMode { SELF, OWNER }
    public enum Origin { INTERNAL_AGENT, MCP }
    public enum Decision { APPROVE, REJECT, WITHDRAW }
    public record RequesterSnapshot(Origin origin, UUID farmId, UUID userId, UUID membershipId,
                                    long membershipVersion, long tokenVersion, UUID conversationId,
                                    String clientId, UUID grantId) {
        public RequesterSnapshot {
            if (origin == null || farmId == null || userId == null || membershipId == null
                    || membershipVersion < 0 || tokenVersion < 0
                    || origin == Origin.INTERNAL_AGENT && (conversationId == null || clientId != null || grantId != null)
                    || origin == Origin.MCP && (conversationId != null || grantId == null || clientId == null
                        || !clientId.matches("[A-Za-z0-9._:-]{1,128}")))
                throw new IllegalArgumentException("Invalid delegated requester binding");
        }
        @Override public String toString() { return "RequesterSnapshot[REDACTED]"; }
    }
    public record OwnerSnapshot(UUID userId, UUID membershipId, long membershipVersion, long tokenVersion) {
        public OwnerSnapshot {
            if (userId == null || membershipId == null || membershipVersion < 0 || tokenVersion < 0)
                throw new IllegalArgumentException("Invalid delegated approver binding");
        }
        @Override public String toString() { return "OwnerSnapshot[REDACTED]"; }
    }
    public record CanonicalRequest(UUID key, String toolName, ApprovalMode mode,
                                   BusinessActionCommand command, String fingerprint) { }
    public record Stored(ProposalSnapshot proposal, RequesterSnapshot requester, OwnerSnapshot approver,
                         Decision decision, UUID decisionActorId) { }
    public record AuthorizedDecision(Stored stored, OwnerSnapshot owner, AuthenticationOrigin authenticationOrigin) {
        public AuthorizedDecision(Stored stored, OwnerSnapshot owner) {
            this(stored, owner, new AuthenticationOrigin(owner.userId(), owner.tokenVersion(), 0));
        }
    }
    public record Filter(String status, int page, int size) { }
    public record Reader(UUID userId, boolean owner) { }
    public record DraftResponse(Kind kind, String message, View proposal) { }
    public record View(UUID proposalId, UUID farmId, String toolName, ApprovalMode approvalMode,
                       String confirmationStatus, String executionStatus, Decision decision, Instant expiresAt,
                       String approvalUrl, JsonNode submittedChanges, UUID requesterId, UUID recorderId,
                       UUID resultResourceId, boolean reportedActualNotPhysicallyVerified) { }
}
