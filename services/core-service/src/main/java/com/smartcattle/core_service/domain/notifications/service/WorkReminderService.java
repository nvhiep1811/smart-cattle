package com.smartcattle.core_service.domain.notifications.service;

import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;
import com.smartcattle.core_service.domain.notifications.api.ReminderNotificationSource;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;

import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import com.smartcattle.core_service.common.time.BusinessClock;
import java.util.UUID;
import java.time.Instant;

@Service
public class WorkReminderService {
    private final WorkReminderRepository repository;
    private final ReminderNotificationSource source;
    private final NotificationEvents events;
    private final BusinessClock clock;
    private final int leadMinutes;

    public WorkReminderService(WorkReminderRepository repository, ReminderNotificationSource source, NotificationEvents events, BusinessClock clock,
            @Value("${app.notifications.reminders.lead-minutes:30}") int leadMinutes) {
        if(leadMinutes<1 || leadMinutes>1440) throw new IllegalArgumentException("Reminder lead-minutes must be 1..1440");
        this.repository=repository;
        this.source=source;
        this.events=events;
        this.clock=clock;
        this.leadMinutes=leadMinutes;
    }

    @Transactional(timeout=30)
    public int remindFarm(UUID farm) {
        if(!repository.lockActiveFarm(farm)) return 0;
        // Read time after lock acquisition: lock waits must not send overdue reminders.
        var now=clock.now();
        var until=now.plusMinutes(leadMinutes);
        int before=repository.inboxCount(farm);
        for(var event:source.due(farm,now,until,Instant.now())) {
            if(event.expiresAt().isAfter(Instant.now())) events.publish(event);
        }
        // Preserve the historical IN_APP count; PUSH-only events intentionally have no inbox row.
        return repository.inboxCount(farm)-before;
    }
}
