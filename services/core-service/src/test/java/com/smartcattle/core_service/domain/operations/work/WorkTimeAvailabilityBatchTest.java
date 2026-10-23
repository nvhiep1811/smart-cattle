package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityQuery;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityState;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Counts SQL at the JDBC boundary, with the real service, policy and repository. No database/provider. */
class WorkTimeAvailabilityBatchTest {
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final LocalDateTime START = LocalDateTime.of(2090, 1, 2, 8, 0);

    @Test void employeePageSizeDoesNotMultiplyPolicyQueries() throws Exception {
        int oneEmployee = readPage(1, 0);
        int hundredEmployees = readPage(100, 0);
        assertThat(hundredEmployees).as("SQL count must not grow with the employee page")
                .isEqualTo(oneEmployee).isLessThanOrEqualTo(8);
    }

    @Test void emptyEmployeePageDoesNotReadAnyTimingPolicies() throws Exception {
        assertThat(readPage(0, 2)).isEqualTo(2);
    }

    private int readPage(int employees, int page) throws Exception {
        var statements = new ArrayList<String>();
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenAnswer(call -> {
            statements.add(call.getArgument(0));
            return 125L;
        });
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(call -> {
            String sql = call.getArgument(0);
            statements.add(sql);
            // Every statement must have an explicit farm fence, including empty results.
            assertThat(List.of(call.getArguments()).subList(2, call.getArguments().length)).contains(FARM);
            if (!sql.startsWith("select m.id,coalesce")) return List.of();
            var rows = new ArrayList<Object>();
            for (int i = 0; i < employees; i++) {
                var row = mock(ResultSet.class);
                when(row.getObject("id", UUID.class)).thenReturn(new UUID(0, i + 2));
                when(row.getString("full_name")).thenReturn("Employee " + i);
                rows.add(call.getArgument(1, RowMapper.class).mapRow(row, i));
            }
            return rows;
        });
        var repository = new WorkTimeRepository(jdbc);
        var policy = new WorkTimeService(repository, null, null, null, null, null, null, null);
        var service = new WorkTimeAvailabilityService(mock(FarmCommandGuard.class),
                mock(OperationsRepository.class), repository, policy);
        var result = service.availability(FARM, new AvailabilityQuery(START, START.plusHours(1),
                START.plusHours(4), null, page, 100, null, null));
        assertThat(result.page().totalElements()).isEqualTo(125);
        assertThat(result.page().totalPages()).isEqualTo(2);
        assertThat(result.page().page()).isEqualTo(page);
        assertThat(result.items()).hasSize(employees).allSatisfy(item -> {
            assertThat(item.state()).isEqualTo(AvailabilityState.AVAILABLE);
            assertThat(item.availabilityVerified()).isTrue();
            assertThat(item.busy()).isEmpty();
            assertThat(item.busyTotal()).isZero();
            assertThat(item.busyTruncated()).isFalse();
            assertThat(item.unknownSources()).isEmpty();
            assertThat(item.unknownTotal()).isZero();
            assertThat(item.unknownTruncated()).isFalse();
            assertThat(item.nextFreeStart()).isEqualTo(START);
        });
        return statements.size();
    }
}
