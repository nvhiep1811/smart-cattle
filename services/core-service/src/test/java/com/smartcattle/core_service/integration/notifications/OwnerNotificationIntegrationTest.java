package com.smartcattle.core_service.integration.notifications;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.notifications.service.WorkReminderService;
import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;
import com.smartcattle.core_service.domain.notifications.api.ReminderNotificationSource;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OwnerNotificationIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void dropOwnedSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkReminderRepository repository;
    @Autowired ReminderNotificationSource reminderSource;
    @Autowired NotificationEvents events;
    @Autowired PlatformTransactionManager transactions;
    record Actor(UUID user, UUID farm, UUID member, String token, UUID barn) {}

    Actor owner() throws Exception {
        String name="notice_"+UUID.randomUUID().toString().replace("-", "");
        var response=mvc.perform(post("/test/farms").with(r->{r.setRemoteAddr(name);return r;})
                .contentType("application/json").content(json.writeValueAsString(Map.of("username",name,
                        "email",name+"@example.test","password","StrongPass!123","farmName",name))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var d=json.readTree(response.getContentAsString()).path("data");
        UUID user=UUID.fromString(d.at("/user/id").asString());
        UUID farm=UUID.fromString(d.at("/user/memberships/0/farmId").asString());
        UUID member=jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?",UUID.class,farm,user);
        UUID barn=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,20,'ACTIVE')",barn,farm,barn.toString());
        return new Actor(user,farm,member,d.path("token").asString(),barn);
    }

    int scan(Actor a,String instant,int minutes) {
        var clock=new OperationsClock(Clock.fixed(Instant.parse(instant),ZoneId.of("Asia/Ho_Chi_Minh")));
        return new WorkReminderService(repository,reminderSource,events,clock,minutes).remindFarm(a.farm());
    }

    UUID care(Actor a,String at,String state,UUID assignee) {
        UUID id=UUID.randomUUID();
        jdbc.update("""
                insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,status,created_by,assigned_membership_id)
                values (?,?,?,'Care',cast(? as timestamp),'NORMAL',?,?,?)
                """,id,a.farm(),a.barn(),at,state,a.user(),assignee);
        return id;
    }

    UUID feeding(Actor a) {
        UUID feed=UUID.randomUUID(),id=UUID.randomUUID();
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,?,'kg',1,'ACTIVE')",feed,a.farm(),feed.toString());
        jdbc.update("""
                insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,
                  start_date,end_date,frequency,status,created_by)
                values (?,?,?,?,1,'08:15','2090-01-01','2090-01-05','DAILY','IN_PROGRESS',?)
                """,id,a.farm(),a.barn(),feed,a.user());
        return id;
    }

    int count(Actor a) {
        return jdbc.queryForObject("select count(*) from notifications where farm_id=?",Integer.class,a.farm());
    }

    @Test void pushOnlyUnassignedCareAndFeedHaveIndependentOccurrencesWithoutInbox() throws Exception {
        var a=owner();
        jdbc.update("insert into notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) values (?,?,'{SCHEDULE}','{PUSH}',false,'Asia/Ho_Chi_Minh')",UUID.randomUUID(),a.member());
        UUID care=care(a,"2090-01-02T08:15:00","PLANNED",null),feed=feeding(a);
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
        assertThat(count(a)).isZero();
        assertThat(jdbc.queryForList("SELECT related_resource_id FROM notification_events WHERE farm_id=?",UUID.class,a.farm())).containsExactlyInAnyOrder(care,feed);
        assertThat(jdbc.queryForList("SELECT channel FROM notification_deliveries WHERE farm_id=?",String.class,a.farm())).containsExactly("PUSH","PUSH");
    }

    @Test void pushOnlyVaccinationReminderDoesNotDependOnAnInboxRow() throws Exception {
        var a=owner(); String cattle=cattle(a);
        var schedule=write(a,"/vaccination-schedules",Map.of("targetScope","CATTLE","cattleIds",List.of(cattle),
                "vaccineName","Vaccine","preventedDisease","Disease","plannedDosage","2 ml","scheduledDate","2090-01-03",
                "scheduledTime","00:00:00","durationMinutes",30),UUID.randomUUID().toString(),201);
        jdbc.update("insert into notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) values (?,?,'{SCHEDULE}','{PUSH}',false,'Asia/Ho_Chi_Minh')",UUID.randomUUID(),a.member());
        assertThat(scan(a,"2090-01-02T16:40:00Z",30)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND related_resource_id=?",Integer.class,a.farm(),UUID.fromString(schedule.path("id").asString()))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries WHERE farm_id=? AND channel='PUSH'",Integer.class,a.farm())).isEqualTo(1);
        assertThat(count(a)).isZero();
    }

    @Test void unassignedCareNotifiesOnlyOwnerWithinWindowAndDeduplicates() throws Exception {
        var a=owner();var outsider=owner();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",UUID.randomUUID(),a.farm(),outsider.user());
        care(a,"2090-01-02T08:00:00","PLANNED",null);
        care(a,"2090-01-02T08:30:00","IN_PROGRESS",null);
        care(a,"2090-01-02T07:59:59","PLANNED",null);
        care(a,"2090-01-02T08:30:01","PLANNED",null);
        care(a,"2090-01-02T08:15:00","COMPLETED",null);
        care(a,"2090-01-02T08:15:00","CANCELLED",null);
        care(a,"2090-01-02T08:15:00","PLANNED",a.member());
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isEqualTo(2);
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
        assertThat(jdbc.queryForList("select recipient_user_id from notifications where farm_id=?",UUID.class,a.farm())).containsOnly(a.user());
        assertThat(count(outsider)).isZero();
    }

    @Test void recurringFeedSuppressesCompletedOccurrenceButNotNextDay() throws Exception {
        var a=owner();UUID source=feeding(a);
        jdbc.update("""
                insert into daily_feed_logs(id,farm_id,barn_id,feed_type_id,schedule_id,occurrence_at,fed_at,
                    quantity,unit,unit_price,cost_amount,status,created_by)
                select gen_random_uuid(),farm_id,barn_id,feed_type_id,id,'2090-01-02 08:15','2090-01-02 08:15',
                    1,'kg',1,1,'ACTIVE',created_by from feeding_schedules where id=?
                """,source);
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
        assertThat(scan(a,"2090-01-03T01:00:00Z",30)).isEqualTo(1);
        assertThat(scan(a,"2090-01-04T01:00:00Z",30)).isEqualTo(1);
        assertThat(scan(a,"2090-01-06T01:00:00Z",30)).isZero();
    }

    @Test void completedCareRecordSuppressesReminderEvenBeforeScheduleStatusRefresh() throws Exception {
        var a=owner();UUID source=care(a,"2090-01-02T08:15:00","PLANNED",null);
        jdbc.update("""
                insert into care_records(id,farm_id,barn_id,schedule_id,performed_at,content,result,created_by)
                values (?,?,?,?,'2090-01-02 08:00','Care','Done',?)
                """,UUID.randomUUID(),a.farm(),a.barn(),source,a.user());
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
    }

    @Test void preferencesDisabledOwnerAndSuspendedFarmSuppressReminders() throws Exception {
        var a=owner();care(a,"2090-01-02T08:15:00","PLANNED",null);
        jdbc.update("insert into notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) values (?,?,'{HEALTH}','{IN_APP}',false,'Asia/Ho_Chi_Minh')",UUID.randomUUID(),a.member());
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
        jdbc.update("update notification_preferences set enabled_types='{SCHEDULE}',channels='{EMAIL}' where farm_membership_id=?",a.member());
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
        jdbc.update("update notification_preferences set channels='{IN_APP}' where farm_membership_id=?",a.member());
        jdbc.update("update users set enabled=false where id=?",a.user());
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
        jdbc.update("update users set enabled=true where id=?",a.user());
        jdbc.update("update farm_memberships set status='DISABLED' where id=?",a.member());
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
        jdbc.update("update farm_memberships set status='ACTIVE' where id=?",a.member());
        jdbc.update("update farms set status='SUSPENDED' where id=?",a.farm());
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isZero();
        jdbc.update("update farms set status='ACTIVE' where id=?",a.farm());
        // Enabling IN_APP never backfills the earlier occurrence; a genuine later schedule is eligible.
        care(a,"2090-01-02T08:20:00","PLANNED",null);
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isEqualTo(1);
    }

    JsonNode write(Actor a,String path,Object body,String key,int expected) throws Exception {
        return json.readTree(mvc.perform(post(path).header("Authorization","Bearer "+a.token())
                        .header("X-Farm-Id",a.farm()).header("Idempotency-Key",key)
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    String cattle(Actor a) throws Exception {
        return write(a,"/cattle",Map.of("code","C"+UUID.randomUUID().toString().substring(0,8),"breed","Brahman",
                "sex","MALE","birthDate","2024-01-01","source","Purchased","entryDate","2026-01-01",
                "purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"),UUID.randomUUID().toString(),201).path("id").asString();
    }

    @Test void vaccinationUsesExistingMidnightOccurrenceAndPendingSelectedTargets() throws Exception {
        var a=owner();String cattle=cattle(a);
        var schedule=write(a,"/vaccination-schedules",Map.of("targetScope","CATTLE","cattleIds",List.of(cattle),
                "vaccineName","Vaccine","preventedDisease","Disease","plannedDosage","2 ml","scheduledDate","2090-01-03",
                "scheduledTime","00:00:00","durationMinutes",30),UUID.randomUUID().toString(),201);
        UUID id=UUID.fromString(schedule.path("id").asString());
        assertThat(scan(a,"2090-01-02T16:40:00Z",30)).isEqualTo(1);
        assertThat(scan(a,"2090-01-02T17:00:00Z",30)).isZero();
        jdbc.update("delete from notifications where farm_id=?",a.farm());
        jdbc.update("update vaccination_targets set status='SKIPPED',reason='Not needed' where schedule_id=?",id);
        assertThat(scan(a,"2090-01-02T16:40:00Z",30)).isZero();
    }

    @Test void healthPriorityFollowsRecordedSeverityAndHttpReplayDoesNotDuplicate() throws Exception {
        var a=owner();String cattle=cattle(a);
        for(String severity: new String[]{"MILD","MODERATE","SEVERE"}) {
            var body=Map.of("cattleId",cattle,"observedAt","2026-01-02T08:00:00","symptoms","Recorded symptoms","severity",severity);
            String key=UUID.randomUUID().toString();
            var record=write(a,"/health-records",body,key,201);
            write(a,"/health-records",body,key,201);
            assertThat(jdbc.queryForList("select priority from notifications where farm_id=? and related_resource_id=?",
                    String.class,a.farm(),UUID.fromString(record.path("id").asString())))
                    .containsExactly(severity.equals("SEVERE")?"HIGH":"NORMAL");
        }
        assertThat(count(a)).isEqualTo(3);
    }

    @Test void healthPreferencesAndTenantBoundaryAreEnforced() throws Exception {
        var a=owner();var other=owner();String cattle=cattle(a);
        var body=Map.of("cattleId",cattle,"observedAt","2026-01-02T08:00:00","symptoms","Recorded symptoms","severity","SEVERE");
        write(other,"/health-records",body,UUID.randomUUID().toString(),404);
        assertThat(count(other)).isZero();
        jdbc.update("insert into notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) values (?,?,'{WORK}','{IN_APP}',false,'Asia/Ho_Chi_Minh')",UUID.randomUUID(),a.member());
        write(a,"/health-records",body,UUID.randomUUID().toString(),201);
        assertThat(count(a)).isZero();
        jdbc.update("update notification_preferences set enabled_types='{HEALTH}' where farm_membership_id=?",a.member());
        write(a,"/health-records",body,UUID.randomUUID().toString(),201);
        assertThat(count(a)).isEqualTo(1);
        assertThat(count(other)).isZero();
    }

    @Test void healthAndReminderRollbackDoesNotConsumeEventKeys() throws Exception {
        var a=owner();String cattle=cattle(a);
        care(a,"2090-01-02T08:15:00","PLANNED",null);
        var body=Map.of("cattleId",cattle,"observedAt","2026-01-02T08:00:00","symptoms","Recorded symptoms","severity","SEVERE");
        String key=UUID.randomUUID().toString();
        jdbc.execute("SAVEPOINT before_notification_commands");
        write(a,"/health-records",body,key,201);
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isEqualTo(1);
        assertThat(count(a)).isEqualTo(2);
        jdbc.execute("ROLLBACK TO SAVEPOINT before_notification_commands");
        assertThat(count(a)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from health_records where farm_id=?",Integer.class,a.farm())).isZero();
        write(a,"/health-records",body,key,201);
        assertThat(scan(a,"2090-01-02T01:00:00Z",30)).isEqualTo(1);
        assertThat(count(a)).isEqualTo(2);
    }

    @Test void workerHealthObservationNotifiesOnlyEnabledOwnerAndHonorsChannel() throws Exception {
        var a=owner();var other=owner();String cattle=cattle(a);
        UUID worker=UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",worker,a.farm(),other.user());
        var actor=new Actor(other.user(),a.farm(),worker,other.token(),a.barn());
        var body=Map.of("cattleId",cattle,"observedAt","2026-01-02T08:00:00","symptoms","Recorded symptoms","severity","SEVERE");
        jdbc.update("update users set enabled=false where id=?",a.user());
        write(actor,"/health-records",body,UUID.randomUUID().toString(),201);
        assertThat(count(a)).isZero();
        jdbc.update("update users set enabled=true where id=?",a.user());
        long before = jdbc.queryForObject("select count(*) from health_records where farm_id=?", Long.class, a.farm());
        jdbc.update("update farm_memberships set status='DISABLED' where id=?",a.member());
        // Without an active owner, write admission must fail before recording anything.
        write(actor,"/health-records",body,UUID.randomUUID().toString(),503);
        assertThat(jdbc.queryForObject("select count(*) from health_records where farm_id=?", Long.class, a.farm()))
                .isEqualTo(before);
        assertThat(count(a)).isZero();
        jdbc.update("update farm_memberships set status='ACTIVE' where id=?",a.member());
        jdbc.update("insert into notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) values (?,?,'{HEALTH}','{EMAIL}',false,'Asia/Ho_Chi_Minh')",UUID.randomUUID(),a.member());
        write(actor,"/health-records",body,UUID.randomUUID().toString(),201);
        assertThat(count(a)).isZero();
        jdbc.update("update notification_preferences set channels='{IN_APP}' where farm_membership_id=?",a.member());
        write(actor,"/health-records",body,UUID.randomUUID().toString(),201);
        assertThat(jdbc.queryForList("select recipient_user_id from notifications where farm_id=?",UUID.class,a.farm())).containsExactly(a.user());
    }

    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void independentConcurrentScansAndRestartUsePersistentDeduplication() throws Exception {
        var a=owner();
        try(var executor=Executors.newFixedThreadPool(2)) {
            care(a,"2090-01-02T08:15:00","PLANNED",null);
            var start=new CountDownLatch(1);
            var first=executor.submit(()->{start.await();return new TransactionTemplate(transactions)
                    .execute(tx->scan(a,"2090-01-02T01:00:00Z",30));});
            var second=executor.submit(()->{start.await();return new TransactionTemplate(transactions)
                    .execute(tx->scan(a,"2090-01-02T01:00:00Z",30));});
            start.countDown();
            assertThat(first.get(15,TimeUnit.SECONDS)+second.get(15,TimeUnit.SECONDS)).isEqualTo(1);
            Integer replay=new TransactionTemplate(transactions).execute(tx->scan(a,"2090-01-02T01:00:00Z",30));
            assertThat(replay).isZero();
            assertThat(count(a)).isEqualTo(1);
        }
    }
}
