package com.smartcattle.core_service.domain.business_tool.api;

import java.util.UUID;

/** Only the source binding and replay comparison needed by application adapters; storage keys stay private. */
public record SourceProposalSnapshot(ProposalSnapshot proposal, String clientId, UUID grantId,
        String fingerprint) { }
