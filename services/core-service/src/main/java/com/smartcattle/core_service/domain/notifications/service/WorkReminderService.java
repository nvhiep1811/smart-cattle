package com.smartcattle.core_service.domain.notifications.service;

import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;

import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.util.UUID;

@Service
public class WorkReminderService {
    private final WorkReminderRepository repository;
    private final OperationsClock clock;
    private final int leadMinutes;

    public WorkReminderService(WorkReminderRepository repository, OperationsClock clock,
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
        return repository.insertDue(farm,now,until)+repository.insertUnassignedDue(farm,now,until);
    }
}
