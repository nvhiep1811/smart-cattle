package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.time.Instant;
import java.util.UUID;

/** Carries only the already-authorized operation's retry metadata, never request content. */
public final class AiUsageException extends AppException {
    private final UUID operationId;
    private final Instant deadline;

    public AiUsageException(ErrorCode code) {
        super(code);
        this.operationId = null;
        this.deadline = null;
    }

    public AiUsageException(UUID operationId, Instant deadline) {
        super(ErrorCode.AI_REQUEST_IN_PROGRESS);
        if (operationId == null || deadline == null) throw new IllegalArgumentException("Pending operation metadata is required");
        this.operationId = operationId;
        this.deadline = deadline;
    }

    public UUID operationId() { return operationId; }
    public Instant deadline() { return deadline; }
}
