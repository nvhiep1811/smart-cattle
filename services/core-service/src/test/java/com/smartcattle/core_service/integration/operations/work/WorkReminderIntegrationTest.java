package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.notifications.service.WorkReminderService;
import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;
import com.smartcattle.core_service.domain.notifications.api.ReminderNotificationSource;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.notifications.service.WorkReminderScheduler;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.flyway.default-schema=phase2c_reminder_verify",
        "spring.jpa.properties.hibernate.default_schema=phase2c_reminder_verify",
        "spring.datasource.hikari.schema=phase2c_reminder_verify"})
@AutoConfigureMockMvc
@Transactional
class WorkReminderIntegrationTest {
    @TestConfiguration
    static class TimeConfig {
        @Bean @Primary OperationsClock reminderClock() {
            return new OperationsClock(Clock.fixed(Instant.parse("2090-01-02T01:00:00Z"),ZoneId.of("Asia/Ho_Chi_Minh")));
        }
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkReminderService reminders;
    @Autowired WorkReminderRepository repository;
    @Autowired ReminderNotificationSource reminderSource;
    @Autowired NotificationEvents events;
    @Autowired OperationsClock clock;
    @Autowired PlatformTransactionManager transactions;
    record Actor(UUID user,UUID farm,UUID member) {}
    private Actor owner() throws Exception {
        String n="remind_"+UUID.randomUUID().toString().replace("-", "");
        JsonNode d=json.readTree(mvc.perform(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;})
                .contentType("application/json").content(json.writeValueAsString(Map.of("username",n,"email",n+"@example.test",
                        "password","StrongPass!123","farmName",n))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID user=UUID.fromString(d.at("/user/id").asText()),farm=UUID.fromString(d.at("/user/memberships/0/farmId").asText());
        return new Actor(user,farm,jdbc.queryForObject("select id from farm_memberships where user_id=? and farm_id=?",UUID.class,user,farm));
    }
    private UUID task(Actor a,String at,String state) {
        UUID barn=UUID.randomUUID(),source=UUID.randomUUID(),task=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,20,'ACTIVE')",barn,a.farm(),barn.toString());
        jdbc.update("""
                insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by)
                values (?,?,?,'Care',?,'NORMAL',?,'PLANNED',?)
                """,source,a.farm(),barn,LocalDateTime.parse(at),a.member(),a.user());
        jdbc.update("""
                insert into work_tasks(id,farm_id,care_schedule_id,scheduled_at,assigned_membership_id,status,created_by,progress_percent)
                values (?,?,?,?,?,?,?,?)
                """,task,a.farm(),source,LocalDateTime.parse(at),a.member(),state,a.user(),state.equals("COMPLETED")?100:0);
        return task;
    }
    private int count(UUID farm) {
        return jdbc.queryForObject("select count(*) from notifications where farm_id=? and type='SCHEDULE'",Integer.class,farm);
    }
    /** A worker of the owner's farm, with their own account. */
    private UUID worker(Actor a) throws Exception {
        var b=owner();UUID member=UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",member,a.farm(),b.user());
        return member;
    }
    private UUID given(Actor a,UUID member,String at,String state) {
        UUID task=UUID.randomUUID();
        jdbc.update("""
                insert into work_tasks(id,farm_id,title,scheduled_at,due_at,priority,assigned_membership_id,status,created_by,progress_percent)
                values (?,?,'Đếm bao cám',?,?,'NORMAL',?,?,?,0)
                """,task,a.farm(),LocalDateTime.parse(at),LocalDateTime.parse(at).plusMinutes(30),member,state,a.user());
        jdbc.update("insert into work_task_specs(work_task_id,farm_id,task_type,review_level) values (?,?,'stockcount','verify')",task,a.farm());
        return task;
    }
    private int titled(UUID user,String title) {
        return jdbc.queryForObject("select count(*) from notifications where recipient_user_id=? and title=?",Integer.class,user,title);
    }
    @Test void theOwnerHearsOnceOfGivenWorkNotStartedHalfAnHourAfterItsTime() throws Exception {
        var a=owner();UUID mai=worker(a);
        // Now is 08:00: 07:30 is half an hour late; 07:45 not yet; 07:00 started; 01:00 too old to raise now.
        UUID late=given(a,mai,"2090-01-02T07:30:00","PLANNED");
        given(a,mai,"2090-01-02T07:45:00","PLANNED");
        given(a,mai,"2090-01-02T07:00:00","IN_PROGRESS");
        given(a,mai,"2090-01-02T01:00:00","PLANNED");
        // Mai already said she cannot do it: the owner knows.
        UUID blocked=given(a,mai,"2090-01-02T07:20:00","PLANNED");
        jdbc.update("update work_task_specs set blocked_reason='EQUIPMENT',blocked_at=now() where work_task_id=?",blocked);
        reminders.remindFarm(a.farm());
        assertThat(titled(a.user(),"Việc trễ giờ chưa bắt đầu")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select related_resource_id from notifications where recipient_user_id=? and title='Việc trễ giờ chưa bắt đầu'",
                UUID.class,a.user())).isEqualTo(late);
        reminders.remindFarm(a.farm());
        assertThat(titled(a.user(),"Việc trễ giờ chưa bắt đầu")).isEqualTo(1);
    }
    @Test void aRedoPastItsDueTimeIsRaisedToTheOwnerAndTheAssignee() throws Exception {
        var a=owner();UUID mai=worker(a);
        UUID task=given(a,mai,"2090-01-02T06:00:00","IN_PROGRESS");
        jdbc.update("update work_task_specs set review_state='RETURNED',redo_due_at='2090-01-02T07:50:00' where work_task_id=?",task);
        UUID later=given(a,mai,"2090-01-02T06:30:00","IN_PROGRESS");
        jdbc.update("update work_task_specs set review_state='RETURNED',redo_due_at='2090-01-02T09:00:00' where work_task_id=?",later);
        reminders.remindFarm(a.farm());
        UUID maiUser=jdbc.queryForObject("select user_id from farm_memberships where id=?",UUID.class,mai);
        assertThat(titled(a.user(),"Quá hạn làm lại")).isEqualTo(1);
        assertThat(titled(maiUser,"Quá hạn làm lại")).isEqualTo(1);
        reminders.remindFarm(a.farm());
        assertThat(titled(a.user(),"Quá hạn làm lại")+titled(maiUser,"Quá hạn làm lại")).isEqualTo(2);
    }

    @Test void pushOnlyAssignedReminderIsRecordedOnceIndependentlyOfInbox() throws Exception {
        var a=owner();UUID task=task(a,"2090-01-02T08:15:00","PLANNED");
        jdbc.update("insert into notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) values (?,?,'{SCHEDULE}','{PUSH}',false,'Asia/Ho_Chi_Minh')",UUID.randomUUID(),a.member());
        assertThat(reminders.remindFarm(a.farm())).isZero();
        assertThat(reminders.remindFarm(a.farm())).isZero();
        assertThat(count(a.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND related_resource_id=? AND event_code='WORK_DUE'",Integer.class,a.farm(),task)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT channel FROM notification_deliveries WHERE farm_id=?",String.class,a.farm())).containsExactly("PUSH");
    }
    @Test void includesWindowBoundariesAndExcludesOverdueFutureAndTerminalTasks() throws Exception {
        var a=owner();
        task(a,"2090-01-02T08:00:00","PLANNED");task(a,"2090-01-02T08:30:00","PLANNED");
        task(a,"2090-01-02T07:59:59","PLANNED");task(a,"2090-01-02T08:30:01","PLANNED");
        task(a,"2090-01-02T08:15:00","COMPLETED");task(a,"2090-01-02T08:15:00","CANCELLED");
        assertThat(reminders.remindFarm(a.farm())).isEqualTo(2);
        assertThat(count(a.farm())).isEqualTo(2);
        assertThat(reminders.remindFarm(a.farm())).isZero();
    }
    @Test void changingRecipientOrTimeCreatesNewReminderButReplayDoesNot() throws Exception {
        var a=owner();var b=owner();UUID member=UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",member,a.farm(),b.user());
        UUID task=task(a,"2090-01-02T08:15:00","PLANNED");
        assertThat(reminders.remindFarm(a.farm())).isEqualTo(1);
        jdbc.update("update work_tasks set assigned_membership_id=? where id=?",member,task);
        assertThat(reminders.remindFarm(a.farm())).isEqualTo(1);
        jdbc.update("update work_tasks set scheduled_at='2090-01-02T08:20:00' where id=?",task);
        assertThat(reminders.remindFarm(a.farm())).isEqualTo(1);
        assertThat(reminders.remindFarm(a.farm())).isZero();
        assertThat(count(a.farm())).isEqualTo(3);
        assertThat(count(b.farm())).isZero();
    }
    @Test void preferencesAndActiveRecipientAreEnforcedWhileQuietHoursDoNotHideInbox() throws Exception {
        var a=owner(); task(a,"2090-01-02T08:15:00","PLANNED");
        jdbc.update("""
                insert into notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,
                  quiet_hours_start,quiet_hours_end,time_zone)
                values (?,?,'{WORK}','{IN_APP}',true,'07:00','09:00','Asia/Ho_Chi_Minh')
                """,UUID.randomUUID(),a.member());
        assertThat(reminders.remindFarm(a.farm())).isZero();
        jdbc.update("update notification_preferences set enabled_types='{SCHEDULE}',channels='{EMAIL}' where farm_membership_id=?",a.member());
        assertThat(reminders.remindFarm(a.farm())).isZero();
        jdbc.update("update notification_preferences set channels='{IN_APP}' where farm_membership_id=?",a.member());
        jdbc.update("update users set enabled=false where id=?",a.user());
        assertThat(reminders.remindFarm(a.farm())).isZero();
        jdbc.update("update users set enabled=true where id=?",a.user());
        jdbc.update("update farm_memberships set status='DISABLED' where id=?",a.member());
        assertThat(reminders.remindFarm(a.farm())).isZero();
        jdbc.update("update farm_memberships set status='ACTIVE' where id=?",a.member());
        // The previous occurrence must not backfill after an IN_APP preference change.
        task(a,"2090-01-02T08:25:00","PLANNED");
        assertThat(reminders.remindFarm(a.farm())).isEqualTo(1);
    }
    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void rollbackDoesNotConsumeDeduplicationKey() throws Exception {
        var a=owner();task(a,"2090-01-02T08:15:00","PLANNED");
        try {
            new TransactionTemplate(transactions).executeWithoutResult(tx->{
                assertThat(reminders.remindFarm(a.farm())).isEqualTo(1);
                tx.setRollbackOnly();
            });
            assertThat(count(a.farm())).isZero();
            assertThat(reminders.remindFarm(a.farm())).isEqualTo(1);
        } finally {cleanup(a);}
    }
    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void freshServiceAndDatabaseConstraintBothPreventDuplicateReminder() throws Exception {
        var a=owner();task(a,"2090-01-02T08:15:00","PLANNED");
        try {
        assertThat(reminders.remindFarm(a.farm())).isEqualTo(1);
        // Recreating the service proves deduplication does not depend on in-memory state.
        var fresh=new WorkReminderService(repository,reminderSource,events,clock,30);
        Integer repeated=new TransactionTemplate(transactions).execute(tx->fresh.remindFarm(a.farm()));
        assertThat(repeated).isZero();
        int copied=jdbc.update("""
                insert into notifications(id,recipient_user_id,farm_id,type,title,content,priority,related_resource_type,
                    related_resource_id,reminder_scheduled_at)
                select gen_random_uuid(),recipient_user_id,farm_id,type,title,content,priority,related_resource_type,
                    related_resource_id,reminder_scheduled_at from notifications where farm_id=?
                on conflict do nothing
                """,a.farm());
        assertThat(copied).isZero();
        assertThat(count(a.farm())).isEqualTo(1);
        } finally {cleanup(a);}
    }
    @Test void configuredLeadWindowAndInactiveFarmAreRespected() throws Exception {
        var a=owner();task(a,"2090-01-02T08:15:00","PLANNED");
        var shortWindow=new WorkReminderService(repository,reminderSource,events,clock,10);
        Integer early=new TransactionTemplate(transactions).execute(tx->shortWindow.remindFarm(a.farm()));
        assertThat(early).isZero();
        jdbc.update("update farms set status='SUSPENDED' where id=?",a.farm());
        assertThat(reminders.remindFarm(a.farm())).isZero();
        assertThat(reminders.remindFarm(UUID.randomUUID())).isZero();
    }
    @Test void schedulerCanRunTwiceWithoutDuplicatingInbox() throws Exception {
        var a=owner();task(a,"2090-01-02T08:15:00","PLANNED");
        var scheduler=new WorkReminderScheduler(repository,reminders,
                new SimpleMeterRegistry(),500,Duration.ofSeconds(15));
        scheduler.scan();scheduler.scan();
        assertThat(count(a.farm())).isEqualTo(1);
    }
    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentScansProduceOnlyOneReminder() throws Exception {
        var a=owner();task(a,"2090-01-02T08:15:00","PLANNED");
        try(var executor=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            var first=executor.submit(()->{start.await();return reminders.remindFarm(a.farm());});
            var second=executor.submit(()->{start.await();return reminders.remindFarm(a.farm());});
            start.countDown();
            assertThat(first.get(15,TimeUnit.SECONDS)+second.get(15,TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(count(a.farm())).isEqualTo(1);
        } finally {cleanup(a);}
    }
    private void cleanup(Actor a) {
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            for(String table:List.of("notification_deliveries","notifications","notification_events","work_tasks","care_schedules","barns","farm_subscriptions","farm_memberships"))
                jdbc.update("delete from "+table+" where farm_id=?",a.farm());
            jdbc.update("delete from sync_change_logs where farm_id=?", a.farm());
            jdbc.update("delete from sync_farm_counters where farm_id=?", a.farm());
            jdbc.update("delete from farms where id=?",a.farm());
            jdbc.update("delete from users where id=?",a.user());
        });
    }
    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentCancellationIsReadAfterFarmLockAndDoesNotSendReminder() throws Exception {
        var a=owner();UUID task=task(a,"2090-01-02T08:15:00","PLANNED");
        var result=new AtomicReference<Future<Integer>>();
        try(var executor=Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx->{
                jdbc.queryForObject("select id from farms where id=? for update",UUID.class,a.farm());
                int blocker=jdbc.queryForObject("select pg_backend_pid()",Integer.class);
                jdbc.update("update work_tasks set status='CANCELLED' where id=?",task);
                result.set(executor.submit(()->reminders.remindFarm(a.farm())));
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                boolean waiting=false;
                while(System.nanoTime()<deadline&&!result.get().isDone()) {
                    waiting=Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                            "select exists(select 1 from pg_stat_activity where ?=any(pg_blocking_pids(pid)))",Boolean.class,blocker));
                    if(waiting)break;
                    try {Thread.sleep(20);} catch(InterruptedException e) {Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                }
                assertThat(waiting).as("reminder waits for cancellation transaction").isTrue();
            });
            assertThat(result.get().get(15,TimeUnit.SECONDS)).isZero();
            assertThat(count(a.farm())).isZero();
        } finally {cleanup(a);}
    }
    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void taskBecomingOverdueWhileWaitingForLockIsNotReminded() throws Exception {
        var a=owner();task(a,"2090-01-02T08:15:00","PLANNED");
        var time=new AtomicReference<>(LocalDateTime.parse("2090-01-02T08:00:00"));
        var movingClock=new OperationsClock(Clock.systemUTC()) {
            @Override public LocalDateTime now() {return time.get();}
        };
        var service=new WorkReminderService(repository,reminderSource,events,movingClock,30);
        var result=new AtomicReference<Future<Integer>>();
        try(var executor=Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx->{
                jdbc.queryForObject("select id from farms where id=? for update",UUID.class,a.farm());
                int blocker=jdbc.queryForObject("select pg_backend_pid()",Integer.class);
                result.set(executor.submit(()->new TransactionTemplate(transactions).execute(inner->service.remindFarm(a.farm()))));
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                boolean waiting=false;
                while(System.nanoTime()<deadline&&!result.get().isDone()) {
                    waiting=Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                            "select exists(select 1 from pg_stat_activity where ?=any(pg_blocking_pids(pid)))",Boolean.class,blocker));
                    if(waiting)break;
                    try {Thread.sleep(20);} catch(InterruptedException e) {Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                }
                assertThat(waiting).isTrue();
                time.set(LocalDateTime.parse("2090-01-02T08:16:00"));
            });
            assertThat(result.get().get(15,TimeUnit.SECONDS)).isZero();
            assertThat(count(a.farm())).isZero();
        } finally {cleanup(a);}
    }
    @Test void schedulerProcessesMultiplePagesAndContinuesAfterOneFarmFailure() throws Exception {
        var a=owner();var farms=new ArrayList<UUID>();
        for(int i=0;i<101;i++) {
            UUID farm=UUID.randomUUID(),member=UUID.randomUUID();
            jdbc.update("insert into farms(id,name,status) values (?,?,'ACTIVE')",farm,"Reminder page "+i);
            jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                    member,farm,a.user());
            task(new Actor(a.user(),farm,member),"2090-01-02T08:15:00","PLANNED");
            farms.add(farm);
        }
        // Select first PostgreSQL UUID order, not Java's signed UUID order.
        UUID failed=jdbc.queryForObject("select min(id::text)::uuid from farms where name like 'Reminder page %'",UUID.class);
        var failingService=new WorkReminderService(repository,reminderSource,events,clock,30) {
            @Override public int remindFarm(UUID farm) {
                if(farm.equals(failed))throw new IllegalStateException("Injected per-farm failure");
                return reminders.remindFarm(farm);
            }
        };
        assertThat(repository.activeFarmsAfter(null)).hasSize(100);
        var scheduler=new WorkReminderScheduler(repository,failingService,
                new SimpleMeterRegistry(),500,Duration.ofSeconds(15));
        scheduler.scan();scheduler.scan();
        for(UUID farm:farms)assertThat(count(farm)).as("farm %s",farm).isEqualTo(farm.equals(failed)?0:1);
    }
}
