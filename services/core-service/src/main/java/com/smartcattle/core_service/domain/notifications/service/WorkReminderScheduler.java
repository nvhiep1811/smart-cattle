package com.smartcattle.core_service.domain.notifications.service;

import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@ConditionalOnProperty(name="app.notifications.reminders.enabled",havingValue="true",matchIfMissing=true)
public class WorkReminderScheduler {
    private final WorkReminderRepository repository;
    private final WorkReminderService service;
    private final MeterRegistry metrics;
    private final Timer duration;
    private final int maxFarms;
    private final long budgetNanos;
    private final LongSupplier nanos;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile UUID cursor;
    private volatile long cycleStarted;

    @Autowired
    public WorkReminderScheduler(WorkReminderRepository repository, WorkReminderService service,
            MeterRegistry metrics,
            @Value("${app.notifications.reminders.max-farms-per-tick:500}") int maxFarms,
            @Value("${app.notifications.reminders.max-tick-duration:PT15S}") Duration budget) {
        this(repository, service, metrics, maxFarms, budget, System::nanoTime);
    }

    WorkReminderScheduler(WorkReminderRepository repository, WorkReminderService service,
            MeterRegistry metrics, int maxFarms, Duration budget, LongSupplier nanos) {
        if (maxFarms < 1 || maxFarms > 10000 || budget == null
                || budget.compareTo(Duration.ofSeconds(1)) < 0 || budget.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IllegalArgumentException("Reminder tick requires 1..10000 farms and a 1s..5m budget");
        }
        this.repository = repository;
        this.service = service;
        this.metrics = metrics;
        this.maxFarms = maxFarms;
        this.budgetNanos = budget.toNanos();
        this.nanos = nanos;
        this.cycleStarted = nanos.getAsLong();
        this.duration = metrics.timer("smartcattle.work.reminder.tick");
        metrics.gauge("smartcattle.work.reminder.cycle.lag.seconds", this,
                worker -> Math.max(0, worker.nanos.getAsLong() - worker.cycleStarted) / 1_000_000_000.0);
    }

    @Scheduled(fixedDelayString="${app.notifications.reminders.scan-delay:PT5M}",
            initialDelayString="${app.notifications.reminders.scan-delay:PT5M}")
    public void scan() {
        if (!running.compareAndSet(false, true)) return;
        long start = nanos.getAsLong();
        int visited = 0;
        var visitedFarms = new HashSet<UUID>();
        try {
            while (visited < maxFarms && nanos.getAsLong() - start < budgetNanos) {
                var farms = repository.activeFarmsAfter(cursor);
                if (farms.isEmpty()) {
                    boolean alreadyAtBeginning = cursor == null;
                    cursor = null;
                    cycleStarted = nanos.getAsLong();
                    if (alreadyAtBeginning) return;
                    // Wrap in this tick; otherwise an exact multiple of the budget wastes a full cadence.
                    continue;
                }
                for (UUID farm : farms) {
                    if (visited >= maxFarms || nanos.getAsLong() - start >= budgetNanos) return;
                    if (!visitedFarms.add(farm)) return; // At most one visit per farm per tick, even after wrap.
                    try { service.remindFarm(farm); }
                    catch (Exception ex) {
                        metrics.counter("smartcattle.work.reminder.failures").increment();
                        log.error("Reminder scan failed for farm {}", farm, ex);
                    }
                    // A failed farm must not starve all later farms.
                    cursor = farm;
                    visited++;
                }
            }
        } finally {
            metrics.counter("smartcattle.work.reminder.farms").increment(visited);
            duration.record(Math.max(0, nanos.getAsLong() - start), TimeUnit.NANOSECONDS);
            running.set(false);
        }
    }
}
