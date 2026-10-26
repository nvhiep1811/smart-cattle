package com.smartcattle.core_service.domain.notifications.service;

import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class WorkReminderSchedulerTest {
    @Test void wrappingCursorUsesTheNextTickBudgetInsteadOfWastingAnEntireCadence() {
        var repository = mock(WorkReminderRepository.class);
        var service = mock(WorkReminderService.class);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID(), d = UUID.randomUUID();
        when(repository.activeFarmsAfter(null)).thenReturn(List.of(a,b,c,d));
        when(repository.activeFarmsAfter(b)).thenReturn(List.of(c,d));
        when(repository.activeFarmsAfter(d)).thenReturn(List.of());
        var scheduler = new WorkReminderScheduler(repository,service,new SimpleMeterRegistry(),2,Duration.ofSeconds(1),()->0L);
        scheduler.scan();
        scheduler.scan();
        scheduler.scan();
        verify(service,times(2)).remindFarm(a);
        verify(service,times(2)).remindFarm(b);
        verify(service).remindFarm(c);
        verify(service).remindFarm(d);
    }

    @Test void shortFarmListIsNotProcessedRepeatedlyWithinOneTick() {
        var repository = mock(WorkReminderRepository.class);
        var service = mock(WorkReminderService.class);
        UUID a = UUID.randomUUID();
        when(repository.activeFarmsAfter(null)).thenReturn(List.of(a));
        when(repository.activeFarmsAfter(a)).thenReturn(List.of());
        var scheduler = new WorkReminderScheduler(repository,service,new SimpleMeterRegistry(),500,Duration.ofSeconds(1),()->0L);
        scheduler.scan();
        verify(service).remindFarm(a);
    }

    @Test void boundedTickContinuesAfterItsLastFarmInsteadOfStarvingLaterFarms() {
        var repository = mock(WorkReminderRepository.class);
        var service = mock(WorkReminderService.class);
        var metrics = new SimpleMeterRegistry();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        when(repository.activeFarmsAfter(null)).thenReturn(List.of(a, b, c));
        when(repository.activeFarmsAfter(a)).thenReturn(List.of(b, c));
        when(repository.activeFarmsAfter(b)).thenReturn(List.of(c));
        when(repository.activeFarmsAfter(c)).thenReturn(List.of());
        var scheduler = new WorkReminderScheduler(repository, service, metrics, 2, Duration.ofSeconds(1), () -> 0L);
        scheduler.scan();
        verify(service).remindFarm(a);
        verify(service).remindFarm(b);
        verify(service, never()).remindFarm(c);
        scheduler.scan();
        verify(service).remindFarm(c);
        scheduler.scan();
        verify(service, times(2)).remindFarm(a);
        assertThat(metrics.get("smartcattle.work.reminder.tick").timer().count()).isEqualTo(3);
    }

    @Test void timeBudgetStopsBeforeStartingAnotherFarmButDoesNotLoseTheCursor() {
        var repository = mock(WorkReminderRepository.class);
        var service = mock(WorkReminderService.class);
        var metrics = new SimpleMeterRegistry();
        var nanos = new AtomicLong();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        when(repository.activeFarmsAfter(null)).thenReturn(List.of(a, b));
        when(repository.activeFarmsAfter(a)).thenReturn(List.of(b));
        when(repository.activeFarmsAfter(b)).thenReturn(List.of());
        doAnswer(invocation -> { nanos.addAndGet(Duration.ofSeconds(2).toNanos()); return 0; })
                .when(service).remindFarm(any());
        var scheduler = new WorkReminderScheduler(repository, service, metrics, 10, Duration.ofSeconds(1), nanos::get);
        scheduler.scan();
        verify(service).remindFarm(a);
        verify(service, never()).remindFarm(b);
        scheduler.scan();
        verify(service).remindFarm(b);
    }

    @Test void failedFarmDoesNotKeepEveryLaterFarmFromBeingVisited() {
        var repository = mock(WorkReminderRepository.class);
        var service = mock(WorkReminderService.class);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        when(repository.activeFarmsAfter(null)).thenReturn(List.of(a,b));
        when(repository.activeFarmsAfter(b)).thenReturn(List.of());
        when(service.remindFarm(a)).thenThrow(new IllegalStateException("fixture"));
        var metrics = new SimpleMeterRegistry();
        var scheduler = new WorkReminderScheduler(repository, service, metrics, 5, Duration.ofSeconds(1), () -> 0L);
        scheduler.scan();
        verify(service).remindFarm(b);
        assertThat(metrics.get("smartcattle.work.reminder.failures").counter().count()).isEqualTo(1);
    }
}
