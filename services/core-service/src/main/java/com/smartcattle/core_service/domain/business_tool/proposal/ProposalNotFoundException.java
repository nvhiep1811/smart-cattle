package com.smartcattle.core_service.domain.business_tool.proposal;

public class ProposalNotFoundException extends RuntimeException {
    public ProposalNotFoundException() {
        super("Agent action proposal not found");
    }
}
