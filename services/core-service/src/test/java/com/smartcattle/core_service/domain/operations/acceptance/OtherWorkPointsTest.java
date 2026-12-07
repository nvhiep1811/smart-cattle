package com.smartcattle.core_service.domain.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.notifications.api.WorkReviewNotifications;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OtherWorkPointsTest {

    @Test
    void awardsOnePointUpToDailyCapOfThree() {
        var book = mock(WorkerPointsRepository.class);
        var service = new WorkerPointsService(
                mock(FarmCommandGuard.class),
                mock(TenantContext.class),
                book,
                mock(AcceptanceRepository.class),
                mock(WorkReviewNotifications.class));

        UUID farm = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID task = UUID.randomUUID();
        UUID cow = UUID.randomUUID();
        LocalDate day = LocalDate.of(2026, 12, 1);
        UUID lineId = UUID.randomUUID();

        when(book.countKindOnDay(farm, member, WorkerPointsService.OTHER_WORK_OK, day)).thenReturn(2);
        when(book.add(eq(farm), eq(member), eq(task), eq(cow), eq(WorkerPointsService.OTHER_WORK_OK),
                eq(1), any(), eq(day), eq(null))).thenReturn(Optional.of(lineId));

        assertThat(service.awardOtherWork(farm, member, task, cow, day)).contains(lineId);
        verify(book).add(eq(farm), eq(member), eq(task), eq(cow), eq(WorkerPointsService.OTHER_WORK_OK),
                eq(1), any(), eq(day), eq(null));
    }

    @Test
    void skipsPointsOnceWorkerReachesDailyCapOfThree() {
        var book = mock(WorkerPointsRepository.class);
        var service = new WorkerPointsService(
                mock(FarmCommandGuard.class),
                mock(TenantContext.class),
                book,
                mock(AcceptanceRepository.class),
                mock(WorkReviewNotifications.class));

        UUID farm = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID task = UUID.randomUUID();
        LocalDate day = LocalDate.of(2026, 12, 1);

        when(book.countKindOnDay(farm, member, WorkerPointsService.OTHER_WORK_OK, day)).thenReturn(3);

        assertThat(service.awardOtherWork(farm, member, task, null, day)).isEmpty();
        verify(book, never()).add(any(), any(), any(), any(), any(), eq(1), any(), any(), any());
    }
}
