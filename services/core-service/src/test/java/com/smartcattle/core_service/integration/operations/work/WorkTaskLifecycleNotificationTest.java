package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CompleteRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.VersionRequest;
import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;
import com.smartcattle.core_service.domain.notifications.api.ReminderNotificationSource;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.service.WorkReminderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class WorkTaskLifecycleNotificationTest extends WorkTaskTestSupport {
    @Autowired WorkReminderRepository reminders;
    @Autowired ReminderNotificationSource reminderSource;
    @Autowired NotificationEvents events;
    private int notices(Fixture f,UUID recipient) { return jdbc.queryForObject("select count(*) from notifications where farm_id=? and recipient_user_id=? and type='WORK'",Integer.class,f.farm(),recipient); }
    @Test void workerCompletionNotifiesOwnerOnceWithoutSensitiveResult() {
        var f=fixture();var task=create(f);String key=UUID.randomUUID().toString();
        as(f.worker(),()->lifecycle.start(f.farm(),task.id(),"start",new VersionRequest(0)));
        for(int i=0;i<2;i++)as(f.worker(),()->lifecycle.complete(f.farm(),task.id(),key,new CompleteRequest(1,"Private farm result")));
        assertThat(notices(f,f.owner())).isEqualTo(1);assertThat(notices(f,f.worker())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select content from notifications where farm_id=? and recipient_user_id=?",String.class,f.farm(),f.owner())).doesNotContain("Private farm result");
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=?",Integer.class,f.farm())).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?",Integer.class,f.farm())).isEqualTo(3);
    }
    @Test void ownerSelfCompletionDoesNotNotifySelfAndPreferencesSuppressDelivery() {
        var f=fixture();var first=create(f);
        as(f.owner(),()->lifecycle.start(f.farm(),first.id(),"start",new VersionRequest(0)));
        as(f.owner(),()->lifecycle.complete(f.farm(),first.id(),"complete",new CompleteRequest(1,"Done")));
        assertThat(notices(f,f.owner())).isZero();
        jdbc.update("insert into notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) values (?,?,'{HEALTH}','{IN_APP}',false,'Asia/Ho_Chi_Minh')",UUID.randomUUID(),f.ownerMember());
        var second=create(f);as(f.worker(),()->lifecycle.start(f.farm(),second.id(),"start",new VersionRequest(0)));
        as(f.worker(),()->lifecycle.complete(f.farm(),second.id(),"complete",new CompleteRequest(1,"Done")));
        assertThat(notices(f,f.owner())).isZero();
    }

    @Test void workCompletionCannotClaimAnActiveWorkerWhoDidNotCompleteTheTask() {
        var f = fixture();
        var task = create(f);
        as(f.owner(), () -> lifecycle.start(f.farm(), task.id(), "owner-start", new VersionRequest(0)));
        var completed = as(f.owner(), () -> lifecycle.complete(f.farm(), task.id(), "owner-complete", new CompleteRequest(1, "Owner completed")));
        var forged = new NotificationEvent(f.farm(), f.owner(), f.ownerMember(), Code.WORK_COMPLETED,
                task.id(), Long.toString(completed.version()), f.worker(), Map.of(), Instant.now().plusSeconds(600));
        assertThatThrownBy(() -> events.publish(forged)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Notification resource binding is not current");
    }
    @Test void reminderIncludesInProgressAndKeepsExistingDeduplication() {
        var f=fixture();var task=create(f);as(f.worker(),()->lifecycle.start(f.farm(),task.id(),"start",new VersionRequest(0)));
        var at=LocalDateTime.of(2090,1,2,8,0);
        var scan=new WorkReminderService(reminders,reminderSource,events,()->at.minusMinutes(15),15);
        assertThat(scan.remindFarm(f.farm())).isEqualTo(1);
        assertThat(scan.remindFarm(f.farm())).isZero();
    }
}
