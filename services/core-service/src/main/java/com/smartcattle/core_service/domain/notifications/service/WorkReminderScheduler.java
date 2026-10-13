package com.smartcattle.core_service.domain.notifications.service;

import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.UUID;

@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name="app.notifications.reminders.enabled",havingValue="true",matchIfMissing=true)
public class WorkReminderScheduler {
    private final WorkReminderRepository repository;
    private final WorkReminderService service;

    @Scheduled(fixedDelayString="${app.notifications.reminders.scan-delay:PT5M}",
            initialDelayString="${app.notifications.reminders.scan-delay:PT5M}")
    public void scan() {
        UUID cursor=null;
        while(true) {
            var farms=repository.activeFarmsAfter(cursor);
            if(farms.isEmpty()) return;
            for(UUID farm:farms) {
                try {service.remindFarm(farm);}
                catch(Exception ex) {log.error("Reminder scan failed for farm {}",farm,ex);}
            }
            cursor=farms.getLast();
        }
    }
}
