package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkTaskScheduledServiceTest {
    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private WorkTaskMaterializationService materializer;

    @Mock
    private OperationsClock clock;

    @InjectMocks
    private WorkTaskScheduledService service;

    @Test
    void nightlyMaterializationUsesTwoCalendarDaysInBusinessTime() {
        UUID farmId = UUID.randomUUID();
        LocalDate today = LocalDate.of(2026, 9, 12);
        when(jdbc.queryForList(anyString(), eq(UUID.class))).thenReturn(List.of(farmId));
        when(clock.now()).thenReturn(today.atTime(1, 0));
        when(materializer.materializeFarmWindow(farmId, today, today.plusDays(1))).thenReturn(2);

        service.scheduleNightlyMaterialization();

        verify(materializer).materializeFarmWindow(farmId, today, today.plusDays(1));
    }

    @Test
    void scheduledJobDeclaresConfiguredBusinessTimezone() throws Exception {
        Method method = WorkTaskScheduledService.class.getMethod("scheduleNightlyMaterialization");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);

        assertThat(scheduled).isNotNull();
        assertThat(scheduled.zone()).isEqualTo("${operations.business-zone:Asia/Ho_Chi_Minh}");
    }
}
