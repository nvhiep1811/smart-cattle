package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;

public class AgentActionProposalExpiredException extends AppException {
    public AgentActionProposalExpiredException() {
        super(ErrorCode.CONFLICT, "Agent action proposal has expired");
    }
}
