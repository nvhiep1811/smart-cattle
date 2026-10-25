package com.smartcattle.core_service.domain.business_tool.proposal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;

public class ProposalExpiredException extends AppException {
    public ProposalExpiredException() {
        super(ErrorCode.CONFLICT, "Agent action proposal has expired");
    }
}
