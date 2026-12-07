package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.common.exception.ErrorCode;

/** An authorized operation was read back in a stored terminal failure state. */
public final class AiTerminalReplayFailure extends AiProviderFailure {
    public AiTerminalReplayFailure(ErrorCode code) {
        super(code, AiFailureEvidence.NO_DISPATCH);
    }
}
