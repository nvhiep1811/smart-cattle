package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.work.WorkTaskMaterializationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WorkNotificationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkService work;
    @Autowired WorkTaskMaterializationService materialization;
    @Autowired PlatformTransactionManager transactions;
    record Actor(UUID user, UUID farm, UUID member, String token) {}
    private Actor owner() throws Exception {
        String n = "notify_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode d = json.readTree(mvc.perform(post("/test/farms")
                .with(r -> {r.setRemoteAddr(n); return r;}).contentType("application/json")
                .content(json.writeValueAsString(Map.of("username", n, "email", n + "@example.test",
                        "password", "StrongPass!123", "farmName", n))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID user = UUID.fromString(d.at("/user/id").asText());
        UUID farm = UUID.fromString(d.at("/user/memberships/0/farmId").asText());
        UUID member = jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?", UUID.class, farm, user);
        return new Actor(user, farm, member, "Bearer " + d.path("token").asText());
    }
    private UUID barn(Actor a) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Barn',20,'ACTIVE')", id,a.farm());
        return id;
    }
    private UUID source(Actor a, LocalDateTime at) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by)
                values (?,?,?,'Inspect cattle',?,'NORMAL',?,'PLANNED',?)
                """, id,a.farm(),barn(a),at,a.member(),a.user());
        return id;
    }
    private int count(UUID farm) {
        return jdbc.queryForObject("select count(*) from notifications where farm_id=?", Integer.class, farm);
    }
    private int workTaskEvents(UUID farm) {
        return jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=? and entity_type='WORK_TASK'", Integer.class, farm);
    }
    private void preferences(Actor a, String types, String channels) {
        jdbc.update("""
                insert into notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,
                  quiet_hours_start,quiet_hours_end,time_zone)
                values (?,?,string_to_array(?,','),string_to_array(?,','),true,'00:00','23:59','Asia/Ho_Chi_Minh')
                on conflict(farm_membership_id) do update set enabled_types=excluded.enabled_types,channels=excluded.channels
                """, UUID.randomUUID(),a.member(),types,channels);
    }
    @Test void careApiCreatesRecipientNotificationAndReplayDoesNotDuplicate() throws Exception {
        var a=owner(); UUID barn=barn(a); String key=UUID.randomUUID().toString();
        var cattle = new HashMap<String,Object>(Map.of("code","COW","breed","Brahman","sex","MALE",
                "birthDate","2024-01-01","source","Purchased","entryDate","2026-01-01","purchasePrice",1000,
                "initialWeightKg",200,"initialHealthStatus","HEALTHY"));
        cattle.put("barnId",barn);
        mvc.perform(post("/cattle").header("Authorization",a.token()).header("X-Farm-Id",a.farm())
                .header("Idempotency-Key",UUID.randomUUID()).contentType("application/json")
                .content(json.writeValueAsString(cattle))).andExpect(status().isCreated());
        String body=json.writeValueAsString(Map.of("barnId",barn,"taskContent","Inspect cattle",
                "scheduledAt","2090-01-02T08:00:00","priority","NORMAL","assignedMembershipId",a.member(),"durationMinutes",30));
        for(int i=0;i<2;i++) mvc.perform(post("/care-schedules").header("Authorization",a.token())
                .header("X-Farm-Id",a.farm()).header("Idempotency-Key",key).contentType("application/json").content(body))
                .andExpect(status().isCreated());
        assertThat(count(a.farm())).isEqualTo(1);
        var row=jdbc.queryForMap("select recipient_user_id,type,related_resource_id,related_resource_type from notifications where farm_id=?",a.farm());
        assertThat(row.get("recipient_user_id")).isEqualTo(a.user());
        assertThat(row.get("type")).isEqualTo("WORK");
        assertThat(row.get("related_resource_type")).isEqualTo("WORK_TASK");
        assertThat(row.get("related_resource_id")).isEqualTo(jdbc.queryForObject("select id from work_tasks where farm_id=?",UUID.class,a.farm()));
    }
    @Test void reassignmentNotifiesNewRecipientButStateOnlyChangesDoNot() throws Exception {
        var a=owner();var b=owner();UUID member=UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",member,a.farm(),b.user());
        var at=LocalDateTime.of(2090,1,2,8,0);UUID source=source(a,at);
        work.occurrence(a.farm(),source,false,at,a.member(),a.user(),"PLANNED");
        work.occurrence(a.farm(),source,false,at,member,a.user(),"PLANNED");
        work.occurrence(a.farm(),source,false,at,member,a.user(),"COMPLETED");
        work.occurrence(a.farm(),source,false,at,member,a.user(),"PLANNED");
        assertThat(count(a.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from notifications where farm_id=? and recipient_user_id=?",Integer.class,a.farm(),b.user())).isEqualTo(1);
    }
    @Test void preferencesFilterDeliveryButQuietHoursDoNotDelayInbox() throws Exception {
        var a=owner();var at=LocalDateTime.of(2090,1,2,8,0);UUID source=source(a,at);
        preferences(a,"HEALTH","IN_APP");
        work.occurrence(a.farm(),source,false,at,a.member(),a.user(),"PLANNED");
        preferences(a,"WORK","EMAIL");
        work.occurrence(a.farm(),source,false,at.plusDays(1),a.member(),a.user(),"PLANNED");
        assertThat(count(a.farm())).isZero();
        preferences(a,"WORK","IN_APP");
        work.occurrence(a.farm(),source,false,at.plusDays(2),a.member(),a.user(),"PLANNED");
        assertThat(count(a.farm())).isEqualTo(1);
    }
    @Test void completedCancelledAndDisabledRecipientsDoNotReceiveAssignment() throws Exception {
        var a=owner();var at=LocalDateTime.of(2090,1,2,8,0);UUID source=source(a,at);
        work.occurrence(a.farm(),source,false,at,a.member(),a.user(),"COMPLETED");
        work.occurrence(a.farm(),source,false,at.plusDays(1),a.member(),a.user(),"CANCELLED");
        jdbc.update("update farm_memberships set status='DISABLED' where id=?",a.member());
        work.occurrence(a.farm(),source,false,at.plusDays(2),a.member(),a.user(),"PLANNED");
        assertThat(count(a.farm())).isZero();
    }
    @Test void scheduledMaterializationCreatesOneNotificationAndIsIdempotent() throws Exception {
        var a=owner();var at=LocalDateTime.of(2090,1,2,8,0);source(a,at);
        assertThat(materialization.materializeFarmWindow(a.farm(),at.toLocalDate(),at.toLocalDate())).isEqualTo(1);
        assertThat(materialization.materializeFarmWindow(a.farm(),at.toLocalDate(),at.toLocalDate())).isZero();
        assertThat(count(a.farm())).isEqualTo(1);
        assertThat(workTaskEvents(a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select payload->>'assignedMembershipId' from sync_change_logs where farm_id=? and entity_type='WORK_TASK'",
                String.class, a.farm())).isEqualTo(a.member().toString());
    }
    @Test void schedulerMaterializesEverySourceBeyondManualCapWithoutDuplicateEvents() throws Exception {
        var a=owner();var at=LocalDateTime.of(2090,1,2,8,0);UUID barn=barn(a);
        jdbc.update("""
                insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by)
                select gen_random_uuid(), ?, ?, 'Inspect ' || n, ?, 'NORMAL', ?, 'PLANNED', ?
                from generate_series(1,1002) as n
                """,a.farm(),barn,at,a.member(),a.user());
        UUID feedType=UUID.randomUUID(),feedSchedule=UUID.randomUUID();
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Hay','kg',1,'ACTIVE')",
                feedType,a.farm());
        jdbc.update("""
                insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,
                    end_date,frequency,assigned_membership_id,status,created_by)
                values (?,?,?,?,1,?,?,?,'ONCE',?,'PLANNED',?)
                """,feedSchedule,a.farm(),barn,feedType,at.toLocalTime(),at.toLocalDate(),at.toLocalDate(),a.member(),a.user());

        assertThat(materialization.materializeFarmWindow(a.farm(),at.toLocalDate(),at.toLocalDate())).isEqualTo(1003);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and care_schedule_id is not null",
                Integer.class,a.farm())).isEqualTo(1002);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and feeding_schedule_id=?",
                Integer.class,a.farm(),feedSchedule)).isEqualTo(1);
        assertThat(workTaskEvents(a.farm())).isEqualTo(1003);
        assertThat(materialization.materializeFarmWindow(a.farm(),at.toLocalDate(),at.toLocalDate())).isZero();
        assertThat(workTaskEvents(a.farm())).isEqualTo(1003);
    }
    @Test void manualMaterializationReplayDoesNotDuplicateNotification() throws Exception {
        var a=owner();var at=LocalDateTime.of(2090,1,2,8,0);source(a,at);
        for(int i=0;i<2;i++) mvc.perform(post("/work-tasks/materialize").header("Authorization",a.token())
                .header("X-Farm-Id",a.farm()).header("Idempotency-Key",UUID.randomUUID())
                .contentType("application/json").content("{\"from\":\"2090-01-02\",\"to\":\"2090-01-02\"}"))
                .andExpect(status().isOk());
        assertThat(count(a.farm())).isEqualTo(1);
        assertThat(workTaskEvents(a.farm())).isEqualTo(1);
    }
    @Test void vaccinationAssignmentNotifiesOnlyOnCreationAndAssigneeChange() throws Exception {
        var a=owner();var b=owner();UUID member=UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",member,a.farm(),b.user());
        UUID source=UUID.randomUUID();var at=LocalDateTime.of(2090,1,2,8,0);
        jdbc.update("""
                insert into vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,
                  scheduled_date,assigned_membership_id,status,created_by)
                values (?,?,'FARM','Vaccine','Disease','2 ml',?,?, 'PLANNED',?)
                """,source,a.farm(),at.toLocalDate(),a.member(),a.user());
        work.vaccinationProgress(a.farm(),source,at,a.member(),a.user(),"PLANNED");
        work.vaccinationProgress(a.farm(),source,at.plusHours(1),a.member(),a.user(),"PLANNED");
        assertThat(count(a.farm())).isEqualTo(1);
        work.vaccinationProgress(a.farm(),source,at,member,a.user(),"PLANNED");
        work.vaccinationProgress(a.farm(),source,at,member,a.user(),"COMPLETED");
        assertThat(count(a.farm())).isEqualTo(2);
    }
    @Test void taskAndNotificationRollbackTogether() throws Exception {
        var a=owner();var at=LocalDateTime.of(2090,1,2,8,0);UUID source=source(a,at);
        work.occurrence(a.farm(),source,false,at,a.member(),a.user(),"PLANNED");
        assertThat(count(a.farm())).isEqualTo(1);
        TestTransaction.flagForRollback();
        TestTransaction.end();
        assertThat(count(a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Integer.class,a.farm())).isZero();
    }
    @Test void unauthorizedRequestCannotCreateTasksOrNotificationsInAnotherFarm() throws Exception {
        var a=owner();var b=owner();var at=LocalDateTime.of(2090,1,2,8,0);source(a,at);
        mvc.perform(post("/work-tasks/materialize").header("Authorization",b.token())
                .header("X-Farm-Id",a.farm()).header("Idempotency-Key",UUID.randomUUID())
                .contentType("application/json").content("{\"from\":\"2090-01-02\",\"to\":\"2090-01-02\"}"))
                .andExpect(status().isForbidden());
        assertThat(count(a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Integer.class,a.farm())).isZero();
    }
    @Test void feedingReconciliationNotifiesChangedAssigneeOnce() throws Exception {
        var a=owner();var b=owner();UUID member=UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",member,a.farm(),b.user());
        UUID barn=barn(a), feed=UUID.randomUUID(),source=UUID.randomUUID();
        var at=LocalDateTime.of(2090,1,2,8,0);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Hay','kg',1,'ACTIVE')",feed,a.farm());
        jdbc.update("""
                insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,
                  end_date,frequency,assigned_membership_id,status,created_by)
                values (?,?,?,?,1,?,?,?,'ONCE',?,'PLANNED',?)
                """,source,a.farm(),barn,feed,at.toLocalTime(),at.toLocalDate(),at.toLocalDate(),a.member(),a.user());
        work.occurrence(a.farm(),source,true,at,a.member(),a.user(),"PLANNED");
        var request=new ScheduleRequest(barn,null,feed,BigDecimal.ONE,at.toLocalTime(),at.toLocalDate(),at.toLocalDate(),Frequency.ONCE,member);
        work.reconcileFeedingPatch(a.farm(),source,request,at.minusDays(1),a.user());
        work.reconcileFeedingPatch(a.farm(),source,request,at.minusDays(1),a.user());
        assertThat(count(a.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from notifications where farm_id=? and recipient_user_id=?",Integer.class,a.farm(),b.user())).isEqualTo(1);
    }
    @Test
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void schedulerWaitsForFarmCommandBeforeReadingCancelledSchedule() throws Exception {
        var a=owner();var at=LocalDateTime.of(2090,1,2,8,0);UUID source=source(a,at);
        var result=new AtomicReference<Future<Integer>>();
        try(var executor=Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                jdbc.queryForObject("select id from farms where id=? for update",UUID.class,a.farm());
                int blocker=jdbc.queryForObject("select pg_backend_pid()",Integer.class);
                jdbc.update("update care_schedules set status='CANCELLED' where id=?",source);
                result.set(executor.submit(() -> materialization.materializeFarmWindow(a.farm(),at.toLocalDate(),at.toLocalDate())));
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                boolean waiting=false;
                while(System.nanoTime()<deadline&&!result.get().isDone()) {
                    waiting=Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                            "select exists(select 1 from pg_stat_activity where ?=any(pg_blocking_pids(pid)))",Boolean.class,blocker));
                    if(waiting)break;
                    try {Thread.sleep(20);} catch(InterruptedException e) {Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                }
                assertThat(waiting).as("scheduler reaches database lock before cancellation commits").isTrue();
            });
            assertThat(result.get().get(15,TimeUnit.SECONDS)).isZero();
            assertThat(count(a.farm())).isZero();
            assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Integer.class,a.farm())).isZero();
        } finally {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                for(String table:List.of("notifications","operations_audit_logs","work_tasks","care_schedules","barns","farm_subscriptions","farm_memberships"))
                    jdbc.update("delete from "+table+" where farm_id=?",a.farm());
                jdbc.update("delete from sync_change_logs where farm_id=?", a.farm());
                jdbc.update("delete from sync_farm_counters where farm_id=?", a.farm());
                jdbc.update("delete from farms where id=?",a.farm());
                jdbc.update("delete from users where id=?",a.user());
            });
        }
    }
}
