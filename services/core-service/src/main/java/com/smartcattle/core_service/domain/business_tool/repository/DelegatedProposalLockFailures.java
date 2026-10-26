package com.smartcattle.core_service.domain.business_tool.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.sql.SQLException;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;

/** Driver error translation stays at the repository boundary, without exposing SQL or retrying mutations. */
final class DelegatedProposalLockFailures {
    private static final Set<String> RETRYABLE = Set.of("55P03", "40P01", "40001");
    private DelegatedProposalLockFailures() { }
    static RuntimeException translate(DataAccessException failure) {
        if (failure instanceof PessimisticLockingFailureException) return busy();
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 16; depth++, cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null && RETRYABLE.contains(sql.getSQLState())) return busy();
        }
        return failure;
    }
    private static AppException busy() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Proposal is busy; retry the same request");
    }
}
