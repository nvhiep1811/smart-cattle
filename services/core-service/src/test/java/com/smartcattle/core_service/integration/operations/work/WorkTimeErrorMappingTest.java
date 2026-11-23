package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.GlobalExceptionHandler;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException.Reason;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import static org.assertj.core.api.Assertions.assertThat;

class WorkTimeErrorMappingTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    private DataIntegrityViolationException database(String state, String constraint) {
        return new DataIntegrityViolationException("Unsafe provider SQL detail", new PSQLException(
                new ServerErrorMessage("SERROR\0C" + state + "\0MUnsafe detail\0n" + constraint + "\0\0")));
    }
    @Test void onlyExactOccupancyConstraintAndSqlStateUseSpecificCode() {
        var known = handler.handleConflict(database("23P01", "ex_work_time_member_no_overlap"));
        assertThat(known.getStatusCode().value()).isEqualTo(409);
        assertThat(known.getBody().getCode()).isEqualTo("WORK_TASK_TIME_CONFLICT");
        assertThat(known.getBody().getMessage()).doesNotContain("Unsafe", "SQL");
        assertThat(handler.handleConflict(database("23P01", "other_exclusion")).getBody().getCode()).isEqualTo("CONFLICT");
        assertThat(handler.handleConflict(database("23503", "ex_work_time_member_no_overlap")).getBody().getCode()).isEqualTo("CONFLICT");
    }
    @Test void typedUnknownTimingUsesSeparateConflictWithSafeDetails() throws Exception {
        var method = Arrays.stream(GlobalExceptionHandler.class.getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals("handleWorkTimeConflict")).findFirst();
        assertThat(method).as("Typed occupancy conflicts must not fall through to HTTP500").isPresent();
        var response = (ResponseEntity<?>) method.orElseThrow().invoke(handler,
                new WorkTimeConflictException(Reason.UNVERIFIED, UUID.randomUUID(), null, List.of()));
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(((ApiResponse<?>)response.getBody()).getCode()).isEqualTo("WORK_TASK_TIME_UNVERIFIED");
    }
}
