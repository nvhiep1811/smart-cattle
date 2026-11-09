package com.smartcattle.core_service.domain.notifications.service;

import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;

import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import com.smartcattle.core_service.common.time.BusinessClock;
import java.util.UUID;

@Service
public class WorkReminderService {
    private final WorkReminderRepository repository;
    private final BusinessClock clock;
    private final int leadMinutes;
    /** Given work not started this long after its time is raised to the owners. */
    static final java.time.Duration LATE=java.time.Duration.ofMinutes(30);
    /** Lateness older than this is not raised (a first run after a pause must not flood the bell). */
    static final java.time.Duration LOOK_BACK=java.time.Duration.ofHours(6);

    public WorkReminderService(WorkReminderRepository repository, BusinessClock clock,
            @Value("${app.notifications.reminders.lead-minutes:30}") int leadMinutes) {
        if(leadMinutes<1 || leadMinutes>1440) throw new IllegalArgumentException("Reminder lead-minutes must be 1..1440");
        this.repository=repository;
        this.clock=clock;
        this.leadMinutes=leadMinutes;
    }

    @Transactional(timeout=30)
    public int remindFarm(UUID farm) {
        if(!repository.lockActiveFarm(farm)) return 0;
        // Read time after lock acquisition: lock waits must not send overdue reminders.
        var now=clock.now();
        var until=now.plusMinutes(leadMinutes);
        return repository.insertDue(farm,now,until)+repository.insertUnassignedDue(farm,now,until)
                +repository.insertLateStart(farm,now,LATE,LOOK_BACK)+repository.insertRedoOverdue(farm,now,LOOK_BACK);
    }
}
