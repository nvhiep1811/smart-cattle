package com.smartcattle.core_service.domain.business_tool.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class DelegatedProposalLockFailuresTest {
    @ParameterizedTest @ValueSource(strings = {"55P03", "40P01", "40001"})
    void retryableDatabaseConflictHasSafeErrorWithoutSqlOrDriverDetails(String state) {
        var original = new UncategorizedSQLException("fixture", "PRIVATE_SQL", new SQLException("PRIVATE_DRIVER", state));
        var translated = DelegatedProposalLockFailures.translate(original);
        assertThat(translated).isInstanceOf(AppException.class);
        assertThat(((AppException) translated).getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(translated.getMessage()).doesNotContain("PRIVATE_SQL", "PRIVATE_DRIVER", state);
        assertThat(translated.getCause()).isNull();
    }
    @Test void unknownDatabaseAndProgrammingErrorsAreNotHiddenAsRetryableConflicts() {
        var integrity = new UncategorizedSQLException("fixture", "fixture", new SQLException("fixture", "23505"));
        assertThat(DelegatedProposalLockFailures.translate(integrity)).isSameAs(integrity);
        var unrelated = new DataIntegrityViolationException("fixture");
        assertThat(DelegatedProposalLockFailures.translate(unrelated)).isSameAs(unrelated);
    }
    @Test void driverFailureWithoutSqlStatePreservesTheOriginalFailure() {
        var original = new UncategorizedSQLException("fixture", "fixture", new SQLException("state absent"));
        assertThatCode(() -> DelegatedProposalLockFailures.translate(original)).doesNotThrowAnyException();
        assertThat(DelegatedProposalLockFailures.translate(original)).isSameAs(original);
    }
}
