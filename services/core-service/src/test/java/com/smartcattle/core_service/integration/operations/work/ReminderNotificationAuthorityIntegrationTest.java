package com.smartcattle.core_service.integration.operations.work;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import com.smartcattle.core_service.domain.notifications.api.ReminderNotificationSource;
import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;
import com.smartcattle.core_service.domain.notifications.service.WorkReminderService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest @Transactional
class ReminderNotificationAuthorityIntegrationTest extends WorkTaskTestSupport {
    @Autowired ReminderNotificationSource source;
    @Autowired NotificationEvents events;
    @Autowired WorkReminderRepository reminderRepository;
    @Autowired List<NotificationResourceAuthority> authorities;
    @Autowired ObjectMapper json;
    private final LocalDateTime businessNow = LocalDateTime.of(2090,1,2,7,45);

    private void scan(Fixture fixture) {
        new WorkReminderService(reminderRepository,source,events,()->businessNow,30).remindFarm(fixture.farm());
    }

    private NotificationEvent queued(Fixture f, UUID task) throws Exception {
        var row=jdbc.queryForMap("SELECT * FROM notification_events WHERE farm_id=? AND related_resource_id=? AND event_code='WORK_DUE'",f.farm(),task);
        return new NotificationEvent(f.farm(),(UUID)row.get("recipient_user_id"),(UUID)row.get("recipient_membership_id"),
                Code.valueOf(row.get("event_code").toString()),task,row.get("occurrence_revision").toString(),
                (UUID)row.get("actor_user_id"),json.readValue(row.get("event_params").toString(),new TypeReference<Map<String,Object>>() {}),
                ((Timestamp)row.get("expires_at")).toInstant());
    }

    private boolean current(NotificationEvent event) {
        return authorities.stream().filter(a->a.codes().contains(event.code())).findFirst().orElseThrow().isCurrent(event);
    }

    @Test void persistedReminderIsCurrentUntilItsActualRecipientIsOffboarded() throws Exception {
        var f=fixture();var task=create(f);scan(f);var event=queued(f,task.id());
        assertThat(current(event)).isTrue();
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?",f.workerMember());
        assertThat(current(event)).isFalse();
    }

    @Test void savedCancellationInvalidatesTheQueuedReminder() throws Exception {
        var f=fixture();var task=create(f);scan(f);var event=queued(f,task.id());
        assertThat(current(event)).isTrue();
        jdbc.update("UPDATE work_tasks SET status='CANCELLED' WHERE farm_id=? AND id=?",f.farm(),task.id());
        assertThat(current(event)).isFalse();
    }

    @Test void farmAndResourceTypeSubstitutionDoNotAuthorizeAnExistingTask() throws Exception {
        var f=fixture();var other=fixture();var task=create(f);scan(f);var event=queued(f,task.id());
        assertThat(current(event)).isTrue();
        assertThat(current(new NotificationEvent(other.farm(),event.recipientUserId(),event.recipientMembershipId(),event.code(),
                task.id(),event.revision(),null,event.params(),event.expiresAt()))).isFalse();
        assertThat(current(new NotificationEvent(f.farm(),event.recipientUserId(),event.recipientMembershipId(),Code.UNASSIGNED_CARE_DUE,
                task.id(),event.revision(),null,event.params(),event.expiresAt()))).isFalse();
    }

    @Test void reminderAuditExpiryUsesRemainingBusinessTimeNotTheFutureCalendarYear() {
        var f=fixture();var task=create(f);
        var rows=source.due(f.farm(),businessNow,businessNow.plusMinutes(30),Instant.parse("2026-11-10T00:00:00Z"));
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().resourceId()).isEqualTo(task.id());
        assertThat(rows.getFirst().expiresAt()).isEqualTo(Instant.parse("2026-11-10T00:16:00Z"));
    }

    @Test void rollbackRemovesCanonicalPushIntentAndDoesNotConsumeTheOccurrence() {
        var f=fixture();create(f);
        jdbc.update("INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) VALUES (?,?,'{SCHEDULE}','{PUSH}',false,'Asia/Ho_Chi_Minh')",UUID.randomUUID(),f.workerMember());
        jdbc.execute("SAVEPOINT before_reminder");scan(f);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries WHERE farm_id=?",Integer.class,f.farm())).isEqualTo(1);
        jdbc.execute("ROLLBACK TO SAVEPOINT before_reminder");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND event_code='WORK_DUE'",Integer.class,f.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries WHERE farm_id=?",Integer.class,f.farm())).isZero();
        scan(f);scan(f);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries WHERE farm_id=?",Integer.class,f.farm())).isEqualTo(1);
    }
}
