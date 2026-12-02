package com.smartcattle.core_service.integration.operations.feeding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@SpringBootTest(properties={"spring.flyway.default-schema=phase1d_feed_verify",
        "spring.jpa.properties.hibernate.default_schema=phase1d_feed_verify", "spring.datasource.hikari.schema=phase1d_feed_verify"})
@AutoConfigureMockMvc
class FeedingCareIntegrationTest {
    @TestConfiguration
    static class BusinessTime {
        @Bean @Primary
        OperationsClock testOperationsClock() {
            return new OperationsClock(Clock.fixed(
                    Instant.parse("2026-09-09T15:00:00Z"),ZoneId.of("Asia/Ho_Chi_Minh")));
        }
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    record Actor(String token, UUID farm, UUID user) {}
    final List<Actor> owners=new ArrayList<>();
    @AfterEach void cleanup() {
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_feed_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for(Actor a:owners) {
                jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?",a.farm());
                for(String t:List.of("work_time_slots","work_time_plan_history","work_time_plans","work_execution_rounds"))jdbc.update("delete from "+t+" where farm_id=?",a.farm());
                for(String t:List.of("notifications","notification_deliveries","notification_events","feed_completeness_confirmations","batch_feed_revisions","cattle_batch_memberships","expense_records","operations_audit_logs","work_tasks","care_records","care_schedules","daily_feed_logs","feeding_schedules","feed_types",
                        "cattle_command_receipts","cattle_audit_logs","growth_records","cattle_movement_records","cattle_intake_records","cattle","barns","production_batches","farm_subscriptions","farm_memberships")) {
                    if(Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null",Boolean.class,"phase1d_feed_verify."+t)))
                        jdbc.update("delete from "+t+" where farm_id=?",a.farm());
                }
                jdbc.update("delete from sync_change_logs where farm_id=?", a.farm());
                jdbc.update("delete from sync_farm_counters where farm_id=?", a.farm());
                jdbc.update("delete from farms where id=?",a.farm());
            }
            for(Actor a:owners) jdbc.update("delete from users where id=?",a.user());
        });
    }
    Actor owner() throws Exception {
        String n="feed_"+UUID.randomUUID().toString().replace("-","");
        var d=call(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;}),
                Map.of("username",n,"email",n+"@example.test","password","StrongPass!123","farmName",n),201);
        Actor a=new Actor(d.path("token").asText(),UUID.fromString(d.at("/user/memberships/0/farmId").asText()),UUID.fromString(d.at("/user/id").asText()));
        owners.add(a);return a;
    }
    Actor worker(Actor a) throws Exception {
        Actor b=owner();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",UUID.randomUUID(),a.farm(),b.user());
        return new Actor(b.token(),a.farm(),b.user());
    }
    UUID membership(Actor a) {return jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?",UUID.class,a.farm(),a.user());}
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Actor a) {return r.header("Authorization","Bearer "+a.token()).header("X-Farm-Id",a.farm());}
    JsonNode call(MockHttpServletRequestBuilder r,Object body,int code) throws Exception {
        if(body!=null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor a,String path,Object body,int code) throws Exception {
        if(path.equals("/care-schedules") && body instanceof Map<?,?> input) {
            var fixture=new HashMap<Object,Object>(input);fixture.put("durationMinutes",30);body=fixture;
        }
        return call(as(post(path),a).header("Idempotency-Key",UUID.randomUUID()),body,code);
    }
    JsonNode patch(Actor a,String path,Object body,int code) throws Exception {
        if((path.startsWith("/feeding-schedules/") || path.startsWith("/care-schedules/")) && body instanceof Map<?,?> input
                && input.keySet().stream().anyMatch(k->List.of("scheduledTime","startDate","endDate","frequency","assignedMembershipId","scheduledAt").contains(k))) {
            var fixture=new HashMap<Object,Object>(input);
            var current=call(as(get(path),a),null,200);fixture.put("expectedTimePlanVersion",current.path("timePlanVersion").asLong());body=fixture;
        }
        return call(as(MockMvcRequestBuilders.patch(path),a).header("Idempotency-Key",UUID.randomUUID()),body,code);
    }
    String feed(Actor a) throws Exception {return write(a,"/feed-types",Map.of("name","Hay","unit","bag","kgPerUnit",10,"referencePrice",25),201).path("id").asText();}
    String[] scope(Actor a) throws Exception {
        String barn=write(a,"/barns",Map.of("name","Barn","capacity",20),201).path("id").asText();
        var c=new HashMap<String,Object>(Map.of("code","COW","breed","Brahman","sex","MALE","birthDate","2024-01-01","source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"));
        c.put("barnId",barn);
        return new String[]{barn,write(a,"/cattle",c,201).path("id").asText()};
    }
    Map<String,Object> schedule(String barn,String feed) {return new HashMap<>(Map.of("barnId",barn,"feedTypeId",feed,"plannedQuantity",2,"scheduledTime","08:00:00","startDate","2026-01-02","endDate","2026-01-02","frequency","ONCE","durationMinutes",30));}
    Map<String,Object> log(String barn,String feed,String schedule) {
        var b=new HashMap<String,Object>(Map.of("barnId",barn,"feedTypeId",feed,"actualQuantity",2,"fedAt","2026-01-02T08:30:00"));
        if(schedule!=null) {b.put("scheduleId",schedule);b.put("occurrenceAt","2026-01-02T08:00:00");}return b;
    }
    @Test void feedTypesRequireOwnerAndFreezePriceAndRetryResponse() throws Exception {
        Actor a=owner();String f=feed(a);String[] s=scope(a);Actor w=worker(a);
        write(w,"/feed-types",Map.of("name","Denied","unit","kg","referencePrice",0),403);
        var b=log(s[0],f,null);String key="same";
        var first=call(as(post("/daily-feed-logs"),a).header("Idempotency-Key",key),b,201);
        assertThat(call(as(post("/daily-feed-logs"),a).header("Idempotency-Key",key),b,201)).isEqualTo(first);
        patch(a,"/feed-types/"+f,Map.of("referencePrice",99,"confirmPriceJump",true),200);
        var saved=call(as(get("/daily-feed-logs/"+first.path("id").asText()),w),null,200);
        assertThat(saved.path("unitPrice").decimalValue()).isEqualByComparingTo("25");
        assertThat(saved.path("quantity").decimalValue()).isEqualByComparingTo("2");
        assertThat(saved.path("quantityKg").decimalValue()).isEqualByComparingTo("20");
        assertThat(saved.path("costAmount").decimalValue()).isEqualByComparingTo("50");
        b.put("actualQuantity",3);call(as(post("/daily-feed-logs"),a).header("Idempotency-Key",key),b,409);
    }
    @Test void unassignedScheduleAllowsOwnerButNotWorkerAndCreatesNoTask() throws Exception {
        Actor a=owner();String f=feed(a);String[] s=scope(a);Actor w=worker(a);
        String id=write(a,"/feeding-schedules",schedule(s[0],f),201).path("id").asText();
        write(w,"/daily-feed-logs",log(s[0],f,id),403);
        write(a,"/daily-feed-logs",log(s[0],f,id),201);
        assertThat(call(as(get("/feeding-schedules/"+id),a),null,200).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(call(as(get("/work-tasks"),a),null,200).path("items").size()).isZero();
    }
    @Test void assignedDailyOccurrenceIsUniqueVoidableAndTaskCompletes() throws Exception {
        Actor a=owner();String f=feed(a);String[] s=scope(a);Actor w=worker(a),other=worker(a);
        var b=schedule(s[0],f);b.put("frequency","DAILY");b.put("endDate","2026-01-03");b.put("assignedMembershipId",membership(w));
        String id=write(a,"/feeding-schedules",b,201).path("id").asText();
        assertThat(call(as(get("/work-tasks"),other),null,200).path("items").size()).isZero();
        write(other,"/daily-feed-logs",log(s[0],f,id),403);
        String result=write(w,"/daily-feed-logs",log(s[0],f,id),201).path("id").asText();
        write(w,"/daily-feed-logs",log(s[0],f,id),409);
        assertThat(call(as(get("/feeding-schedules/"+id),a),null,200).path("status").asText()).isEqualTo("IN_PROGRESS");
        var tasks=call(as(get("/work-tasks"),w),null,200);
        assertThat(tasks.path("items").findValuesAsText("status")).contains("COMPLETED");
        write(w,"/daily-feed-logs/"+result+"/void",Map.of("reason","Correction"),403);
        write(a,"/daily-feed-logs/"+result+"/void",Map.of("reason","Correction"),200);
        write(w,"/daily-feed-logs",log(s[0],f,id),201);
        assertThat(call(as(get("/daily-feed-logs/"+result),a),null,200).path("status").asText()).isEqualTo("VOIDED");
    }
    @Test void scopeReferencesDatesAndInactiveAssigneesAreValidated() throws Exception {
        Actor a=owner(),b=owner();String f=feed(a);String[] s=scope(a),foreign=scope(b);
        var body=schedule(foreign[0],f);write(a,"/feeding-schedules",body,404);
        body=schedule(s[0],f);body.put("productionBatchId",UUID.randomUUID());write(a,"/feeding-schedules",body,400);
        body=schedule(s[0],f);body.put("assignedMembershipId",membership(b));write(a,"/feeding-schedules",body,404);
        Actor w=worker(a);jdbc.update("update farm_memberships set status='DISABLED' where id=?",membership(w));
        body=schedule(s[0],f);body.put("assignedMembershipId",membership(w));write(a,"/feeding-schedules",body,409);
        body=schedule(s[0],f);body.put("endDate","2026-01-03");write(a,"/feeding-schedules",body,400);
        var l=log(s[0],f,null);l.put("fedAt","2099-01-01T08:00:00");write(a,"/daily-feed-logs",l,400);
        call(as(get("/feed-types").param("size","51"),a),null,400);
        call(as(get("/care-records").param("page","-1"),a),null,400);
    }
    @Test void mismatchedAndCancelledSchedulesCannotProduceResults() throws Exception {
        Actor a=owner();String f=feed(a);String[] s=scope(a);
        String id=write(a,"/feeding-schedules",schedule(s[0],f),201).path("id").asText();
        String f2=write(a,"/feed-types",Map.of("name","Grass","unit","kg","referencePrice",1),201).path("id").asText();
        write(a,"/daily-feed-logs",log(s[0],f2,id),400);
        var l=log(s[0],f,id);l.put("occurrenceAt","2026-01-03T08:00:00");write(a,"/daily-feed-logs",l,400);
        patch(a,"/feeding-schedules/"+id,Map.of("status","COMPLETED"),400);
        patch(a,"/feeding-schedules/"+id,Map.of("status","CANCELLED"),200);
        write(a,"/daily-feed-logs",log(s[0],f,id),409);
    }
    @Test void carePreservesHistoryAndRejectsInactiveCattleAndEmptyBarn() throws Exception {
        Actor a=owner();String[] s=scope(a);Actor w=worker(a);
        var b=new HashMap<String,Object>(Map.of("cattleId",s[1],"taskContent","Inspect skin","scheduledAt","2026-01-02T09:00:00","priority","NORMAL"));
        String id=write(a,"/care-schedules",b,201).path("id").asText();
        var r=new HashMap<String,Object>(Map.of("cattleId",s[1],"scheduleId",id,"performedAt","2026-01-02T09:30:00","content","Inspected","result","Healthy"));
        write(w,"/care-records",r,403);write(a,"/care-records",r,201);write(a,"/care-records",r,409);
        patch(a,"/care-schedules/"+id,Map.of("status","CANCELLED"),409);
        call(as(delete("/cattle/"+s[1]),a).header("Idempotency-Key","delete"),null,409);
        r.remove("scheduleId");
        for(String state:List.of("SOLD","EXITED")) {
            jdbc.update("update cattle set status=? where id=?",state,UUID.fromString(s[1]));
            write(a,"/care-records",r,409);write(a,"/care-schedules",b,409);
        }
        String empty=write(a,"/barns",Map.of("name","Empty","capacity",10),201).path("id").asText();
        b.remove("cattleId");b.put("barnId",empty);write(a,"/care-schedules",b,409);
    }
    @Test void outOfOrderDailyResultsNeverReopenCompletedTaskAndCompleteBoundedSchedule() throws Exception {
        Actor a=owner();String f=feed(a);String[] s=scope(a);Actor w=worker(a);
        var b=schedule(s[0],f);b.put("frequency","DAILY");b.put("endDate","2026-01-03");b.put("assignedMembershipId",membership(w));
        String id=write(a,"/feeding-schedules",b,201).path("id").asText();
        var later=log(s[0],f,id);later.put("occurrenceAt","2026-01-03T08:00:00");later.put("fedAt","2026-01-03T08:30:00");
        write(w,"/daily-feed-logs",later,201);write(w,"/daily-feed-logs",log(s[0],f,id),201);
        assertThat(call(as(get("/work-tasks"),w),null,200).path("items").findValuesAsText("status")).containsOnly("COMPLETED");
        assertThat(call(as(get("/feeding-schedules/"+id),a),null,200).path("status").asText()).isEqualTo("COMPLETED");
    }
    @Test void voidOnCancelledDailyScheduleCancelsTaskAndKeepsSnapshotAndAudit() throws Exception {
        Actor a=owner();String f=feed(a);String[] s=scope(a);Actor w=worker(a);
        var b=schedule(s[0],f);b.put("frequency","DAILY");b.put("endDate","2026-01-03");b.put("assignedMembershipId",membership(w));
        String id=write(a,"/feeding-schedules",b,201).path("id").asText();
        String log=write(w,"/daily-feed-logs",log(s[0],f,id),201).path("id").asText();
        patch(a,"/feeding-schedules/"+id,Map.of("status","CANCELLED"),200);
        write(a,"/daily-feed-logs/"+log+"/void",Map.of("reason","Wrong count"),200);
        assertThat(call(as(get("/work-tasks"),w),null,200).path("items").findValuesAsText("status")).containsOnly("CANCELLED");
        var old=call(as(get("/daily-feed-logs/"+log),a),null,200);
        assertThat(old.path("costAmount").decimalValue()).isEqualByComparingTo("50");
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_id=? and action='VOID'",Integer.class,a.farm(),UUID.fromString(log))).isEqualTo(1);
    }
    @Test void businessTimeDoesNotUseJvmZoneAndScheduleEditsStayFuture() throws Exception {
        Actor a=owner();String f=feed(a);String[] s=scope(a);
        var actual=log(s[0],f,null);actual.put("fedAt","2026-09-09T21:59:00");write(a,"/daily-feed-logs",actual,201);
        actual.put("fedAt","2026-09-09T22:01:00");write(a,"/daily-feed-logs",actual,400);
        var b=schedule(s[0],f);b.put("startDate","2026-09-10");b.put("endDate","2026-09-10");
        String id=write(a,"/feeding-schedules",b,201).path("id").asText();
        patch(a,"/feeding-schedules/"+id,Map.of("plannedQuantity",3),200);
        patch(a,"/feeding-schedules/"+id,Map.of("startDate","2026-09-09","endDate","2026-09-09"),400);
    }
    @Test void assignedCareCompletesOnlyOwnTaskAndForeignReadsAreHidden() throws Exception {
        Actor a=owner(),foreign=owner();String[] s=scope(a);Actor w=worker(a),other=worker(a);
        var b=Map.of("cattleId",s[1],"taskContent","Inspect","scheduledAt","2026-01-02T09:00:00","priority","HIGH","assignedMembershipId",membership(w));
        String id=write(a,"/care-schedules",b,201).path("id").asText();
        var r=Map.of("cattleId",s[1],"scheduleId",id,"performedAt","2026-01-02T09:30:00","content","Checked","result","OK");
        write(other,"/care-records",r,403);String result=write(w,"/care-records",r,201).path("id").asText();
        call(as(get("/care-records/"+result),foreign),null,404);
        var tasks=call(as(get("/work-tasks"),w),null,200);assertThat(tasks.at("/items/0/status").asText()).isEqualTo("COMPLETED");
        call(as(get("/work-tasks/"+tasks.at("/items/0/id").asText()),other),null,404);
        assertThat(call(as(get("/care-records"),foreign),null,200).path("items").size()).isZero();
    }
    @Test void unknownConversionStaysNullAndFeedHistoryBlocksBatchChange() throws Exception {
        Actor a=owner();String[] s=scope(a);
        String f=write(a,"/feed-types",Map.of("name","Bucket","unit","bucket","referencePrice",0),201).path("id").asText();
        var l=write(a,"/daily-feed-logs",log(s[0],f,null),201);assertThat(l.path("quantityKg").isNull()).isTrue();
        String batch=write(a,"/production-batches",Map.of("name","Batch","startDate","2026-01-01"),201).path("id").asText();
        patch(a,"/cattle/"+s[1],Map.of("productionBatchId",batch),409);
        write(a,"/feed-types",Map.of("name","Bucket","unit","kg","referencePrice",1),409);
        write(a,"/feed-types",Map.of("name","Bad","unit","kg","referencePrice",-1),400);
        write(a,"/feed-types",Map.of("name","Bad","unit","kg","kgPerUnit",0,"referencePrice",0),400);
        for(String path:List.of("/feed-types","/feeding-schedules","/daily-feed-logs","/care-schedules","/care-records","/work-tasks")) {
            call(as(get(path).param("size","0"),a),null,400);call(as(get(path).param("size","50"),a),null,200);
        }
    }
    @Test void concurrentResultsAreAtomicAndDoNotLeaveDuplicateAuditOrReceipts() throws Exception {
        Actor a=owner();String f=feed(a);String[] s=scope(a);
        String id=write(a,"/feeding-schedules",schedule(s[0],f),201).path("id").asText();
        String body=json.writeValueAsString(log(s[0],f,id));
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var results=new ArrayList<Future<Integer>>();
            for(int i=0;i<2;i++)results.add(pool.submit(()->{
                start.await();return mvc.perform(as(post("/daily-feed-logs"),a).header("Idempotency-Key",UUID.randomUUID())
                        .contentType("application/json").content(body)).andReturn().getResponse().getStatus();
            }));
            start.countDown();assertThat(List.of(results.get(0).get(20,TimeUnit.SECONDS),results.get(1).get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(201,409);
        }
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='FEED_LOG'",Integer.class,a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/daily-feed-logs'",Integer.class,a.farm())).isEqualTo(1);
    }
    @Test void deletedCattleInactiveBarnForeignFeedAndMissingKeyAreRejected() throws Exception {
        Actor a=owner(),other=owner();String[] s=scope(a);String f=feed(other);
        write(a,"/daily-feed-logs",log(s[0],f,null),404);
        call(as(post("/feed-types"),a),Map.of("name","Missing key","unit","kg","referencePrice",0),400);
        var b=Map.of("cattleId",s[1],"taskContent","Inspect","scheduledAt","2026-01-02T09:00:00","priority","NORMAL");
        jdbc.update("update cattle set deleted_at=now() where farm_id=? and id=?",a.farm(),UUID.fromString(s[1]));
        write(a,"/care-schedules",b,404);
        jdbc.update("update cattle set deleted_at=null where farm_id=? and id=?",a.farm(),UUID.fromString(s[1]));
        jdbc.update("update barns set status='INACTIVE' where farm_id=? and id=?",a.farm(),UUID.fromString(s[0]));
        write(a,"/care-records",Map.of("barnId",s[0],"performedAt","2026-01-02T09:30:00","content","Checked","result","OK"),409);
        jdbc.update("update users set platform_role='SUPER_ADMIN' where id=?",other.user());
        call(get("/care-records").header("Authorization","Bearer "+other.token()).header("X-Farm-Id",a.farm()),null,403);
    }
    @Test void workerScheduleReadsAreAssignmentScopedBeforePagination() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);Actor w=worker(a),other=worker(a);
        for(String route:List.of("/feeding-schedules","/care-schedules")) {
            Map<String,Object> b=route.equals("/feeding-schedules")?schedule(s[0],f):new HashMap<>(Map.of("cattleId",s[1],"taskContent","Inspect","scheduledAt","2026-01-02T09:00:00","priority","NORMAL"));
            String unassigned=write(a,route,b,201).path("id").asText();
            b.put("assignedMembershipId",membership(other));String others=write(a,route,b,201).path("id").asText();
            b.put("assignedMembershipId",membership(w));String own=write(a,route,b,201).path("id").asText();
            var page=call(as(get(route).param("size","1"),w),null,200);
            assertThat(page.at("/page/totalElements").asInt()).isEqualTo(1);
            assertThat(page.at("/items/0/id").asText()).isEqualTo(own);
            call(as(get(route+"/"+unassigned),w),null,404);call(as(get(route+"/"+others),w),null,404);
            call(as(get(route+"/"+own),w),null,200);
            assertThat(call(as(get(route),a),null,200).at("/page/totalElements").asInt()).isEqualTo(3);
        }
        call(as(get("/feed-types/"+f),other),null,200);
        String direct=write(a,"/daily-feed-logs",log(s[0],f,null),201).path("id").asText();
        call(as(get("/daily-feed-logs/"+direct),other),null,200);
    }
    @Test void materializeMissedDaysIsAssignedScopedIdempotentAndDoesNotCreateActuals() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);Actor w=worker(a),other=worker(a);
        var b=schedule(s[0],f);b.put("frequency","DAILY");b.put("endDate","2026-01-05");
        write(a,"/feeding-schedules",b,201);
        b.put("assignedMembershipId",membership(other));write(a,"/feeding-schedules",b,201);
        b.put("assignedMembershipId",membership(w));String own=write(a,"/feeding-schedules",b,201).path("id").asText();
        long before=jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Long.class,a.farm());
        call(as(get("/work-tasks"),w),null,200);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Long.class,a.farm())).isEqualTo(before);
        var window=Map.of("from","2026-01-04","to","2026-01-05");
        var first=call(as(post("/work-tasks/materialize"),w).header("Idempotency-Key","window"),window,200);
        assertThat(call(as(post("/work-tasks/materialize"),w).header("Idempotency-Key","window"),window,200)).isEqualTo(first);
        write(w,"/work-tasks/materialize",window,200);
        call(as(post("/work-tasks/materialize"),w).header("Idempotency-Key","window"),Map.of("from","2026-01-03","to","2026-01-05"),409);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and feeding_schedule_id=?",Integer.class,a.farm(),UUID.fromString(own))).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and scheduled_at::date between date '2026-01-04' and date '2026-01-05'",Integer.class,a.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='WORK_TASK' and action='CREATE'",Integer.class,a.farm())).isEqualTo(4);
        write(a,"/work-tasks/materialize",window,200);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and scheduled_at::date between date '2026-01-04' and date '2026-01-05'",Integer.class,a.farm())).isEqualTo(4);
    }
    @Test void materializePreservesCompletedAndCancelledHistoryAndIncludesOnceAndCare() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);Actor w=worker(a);
        var b=schedule(s[0],f);b.put("assignedMembershipId",membership(w));
        String once=write(a,"/feeding-schedules",b,201).path("id").asText();
        write(w,"/daily-feed-logs",log(s[0],f,once),201);
        b.put("frequency","DAILY");b.put("endDate","2026-01-04");
        String cancelled=write(a,"/feeding-schedules",b,201).path("id").asText();
        patch(a,"/feeding-schedules/"+cancelled,Map.of("status","CANCELLED"),200);
        String daily=write(a,"/feeding-schedules",b,201).path("id").asText();
        // A cancelled occurrence is history even if the source remains noncancelled.
        jdbc.update("update work_tasks set status='CANCELLED' where farm_id=? and feeding_schedule_id=?",a.farm(),UUID.fromString(daily));
        String care=write(a,"/care-schedules",Map.of("cattleId",s[1],"taskContent","Inspect","scheduledAt","2026-01-03T09:00:00","priority","NORMAL","assignedMembershipId",membership(w)),201).path("id").asText();
        write(a,"/work-tasks/materialize",Map.of("from","2026-01-02","to","2026-01-04"),200);
        assertThat(jdbc.queryForObject("select status from work_tasks where farm_id=? and feeding_schedule_id=?",String.class,a.farm(),UUID.fromString(once))).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and feeding_schedule_id=?",Integer.class,a.farm(),UUID.fromString(cancelled))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select status from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at='2026-01-02 08:00:00'",String.class,a.farm(),UUID.fromString(daily))).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and care_schedule_id=?",Integer.class,a.farm(),UUID.fromString(care))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
    }
    @Test void materializeRejectsInvalidWindowsMissingKeyAndForeignFarm() throws Exception {
        Actor a=owner(),foreign=owner();var valid=Map.of("from","2026-01-01","to","2026-01-31");
        write(a,"/work-tasks/materialize",valid,200);
        write(a,"/work-tasks/materialize",Map.of("from","2026-01-01","to","2026-02-01"),400);
        write(a,"/work-tasks/materialize",Map.of("from","2026-01-02","to","2026-01-01"),400);
        write(a,"/work-tasks/materialize",Map.of("from","2026-01-01"),400);
        call(as(post("/work-tasks/materialize"),a),valid,400);
        call(post("/work-tasks/materialize").header("Authorization","Bearer "+foreign.token()).header("X-Farm-Id",a.farm()).header("Idempotency-Key","foreign"),valid,403);
    }
    @Test void materializeRejectsTooManySchedulesBeforeAnyTaskAuditOrReceipt() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);
        jdbc.update("""
                insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,end_date,frequency,assigned_membership_id,status,created_by)
                select gen_random_uuid(),?,?,?,2,time '08:00',date '2026-01-01',date '2026-01-01','ONCE',?,'PLANNED',? from generate_series(1,1001)
                """,a.farm(),UUID.fromString(s[0]),UUID.fromString(f),membership(a),a.user());
        write(a,"/work-tasks/materialize",Map.of("from","2026-01-01","to","2026-01-01"),400);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='WORK_TASK'",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/work-tasks/materialize'",Integer.class,a.farm())).isZero();
    }
    @Test void materializeRejectsTooManyOccurrencesBeforeAnyTaskAuditOrReceipt() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);
        jdbc.update("""
                insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,end_date,frequency,assigned_membership_id,status,created_by)
                select gen_random_uuid(),?,?,?,2,time '08:00',date '2026-01-01',date '2026-01-31','DAILY',?,'PLANNED',? from generate_series(1,323)
                """,a.farm(),UUID.fromString(s[0]),UUID.fromString(f),membership(a),a.user());
        write(a,"/work-tasks/materialize",Map.of("from","2026-01-01","to","2026-01-31"),400);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='WORK_TASK'",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/work-tasks/materialize'",Integer.class,a.farm())).isZero();
    }
    @Test void unitChangeIsRejectedWhenAnyScheduleOrLogReferencesType() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);
        String schedule=write(a,"/feeding-schedules",schedule(s[0],f),201).path("id").asText();
        patch(a,"/feeding-schedules/"+schedule,Map.of("status","CANCELLED"),200);
        patch(a,"/feed-types/"+f,Map.of("unit","kg","referencePrice",3,"kgPerUnit",1),409);
        String direct=write(a,"/feed-types",Map.of("name","Direct","unit","bag","kgPerUnit",10,"referencePrice",25),201).path("id").asText();
        String result=write(a,"/daily-feed-logs",log(s[0],direct,null),201).path("id").asText();
        write(a,"/daily-feed-logs/"+result+"/void",Map.of("reason","Correction"),200);
        patch(a,"/feed-types/"+direct,Map.of("unit","kg","referencePrice",3,"kgPerUnit",1),409);
    }
    @Test void unitChangeOfUnusedTypeRequiresNewPriceAndResetsConversion() throws Exception {
        Actor a=owner();String f=feed(a);
        patch(a,"/feed-types/"+f,Map.of("unit","bucket"),400);
        var changed=patch(a,"/feed-types/"+f,Map.of("unit","bucket","referencePrice",7),200);
        assertThat(changed.path("kgPerUnit").isNull()).isTrue();
        assertThat(changed.path("referencePrice").decimalValue()).isEqualByComparingTo("7");
        changed=patch(a,"/feed-types/"+f,Map.of("unit","crate","referencePrice",12,"kgPerUnit",4),200);
        assertThat(changed.path("kgPerUnit").decimalValue()).isEqualByComparingTo("4");
    }
    @Test void unitKgCannotCarryNonCanonicalConversion() throws Exception {
        Actor a=owner();String f=feed(a);
        patch(a,"/feed-types/"+f,Map.of("unit","kg","referencePrice",2,"kgPerUnit",10),400);
        var changed=patch(a,"/feed-types/"+f,Map.of("unit","kg","referencePrice",2,"kgPerUnit",1),200);
        assertThat(changed.path("kgPerUnit").decimalValue()).isEqualByComparingTo("1");
        patch(a,"/feed-types/"+f,Map.of("kgPerUnit",2),400);
    }
    @Test void unitSameConversionCorrectionChangesOnlyNewLogSnapshots() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);
        String first=write(a,"/daily-feed-logs",log(s[0],f,null),201).path("id").asText();
        patch(a,"/feed-types/"+f,Map.of("kgPerUnit",4,"referencePrice",12),200);
        var old=call(as(get("/daily-feed-logs/"+first),a),null,200);
        assertThat(old.path("quantityKg").decimalValue()).isEqualByComparingTo("20");
        assertThat(old.path("costAmount").decimalValue()).isEqualByComparingTo("50");
        var newer=write(a,"/daily-feed-logs",log(s[0],f,null),201);
        assertThat(newer.path("quantityKg").decimalValue()).isEqualByComparingTo("8");
        assertThat(newer.path("costAmount").decimalValue()).isEqualByComparingTo("24");
    }
    @Test void round2MaterializedTasksRemainPlannedAndFollowPatchedAssignee() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);Actor w=worker(a),next=worker(a);
        var b=schedule(s[0],f);b.put("frequency","DAILY");b.put("startDate","2026-09-10");b.put("endDate","2026-09-12");b.put("assignedMembershipId",membership(w));
        String id=write(a,"/feeding-schedules",b,201).path("id").asText();
        var window=Map.of("from","2026-09-10","to","2026-09-12");write(a,"/work-tasks/materialize",window,200);
        var before=call(as(get("/work-tasks"),w),null,200).path("items").findValuesAsText("id");
        patch(a,"/feeding-schedules/"+id,Map.of("plannedQuantity",7),200);
        write(a,"/work-tasks/materialize",window,200);
        var quantityTasks=call(as(get("/work-tasks"),w),null,200).path("items");
        assertThat(quantityTasks.findValuesAsText("status")).hasSize(3).containsOnly("PLANNED");
        assertThat(quantityTasks.findValuesAsText("id")).containsExactlyInAnyOrderElementsOf(before);
        patch(a,"/feeding-schedules/"+id,Map.of("assignedMembershipId",membership(next)),200);
        write(next,"/work-tasks/materialize",window,200);
        var tasks=call(as(get("/work-tasks"),next),null,200).path("items");
        assertThat(tasks.findValuesAsText("status")).hasSize(3).containsOnly("PLANNED");
        assertThat(tasks.findValuesAsText("id")).containsExactlyInAnyOrderElementsOf(before);
        assertThat(tasks.findValuesAsText("assignedMembershipId")).containsOnly(membership(next).toString());
        assertThat(call(as(get("/work-tasks"),w),null,200).path("items").size()).isZero();
    }
    @Test void round2ScheduleTimePatchReconcilesWindowAndRetainsHistory() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);Actor w=worker(a);
        var b=schedule(s[0],f);b.put("frequency","DAILY");b.put("startDate","2026-09-10");b.put("endDate","2026-09-12");b.put("assignedMembershipId",membership(w));
        String id=write(a,"/feeding-schedules",b,201).path("id").asText();
        var window=Map.of("from","2026-09-10","to","2026-09-12");write(a,"/work-tasks/materialize",window,200);
        patch(a,"/feeding-schedules/"+id,Map.of("scheduledTime","10:00:00"),200);
        // PATCH itself reconciles already materialized dates; GET has no writes.
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and status='PLANNED' and scheduled_at::time=time '10:00'",Integer.class,a.farm())).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and status='CANCELLED' and scheduled_at::time=time '08:00'",Integer.class,a.farm())).isEqualTo(3);
        patch(a,"/feeding-schedules/"+id,Map.of("scheduledTime","08:00:00"),200);
        write(a,"/work-tasks/materialize",window,200);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and status='PLANNED' and scheduled_at::time=time '08:00'",Integer.class,a.farm())).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Integer.class,a.farm())).isEqualTo(6);
        patch(a,"/feeding-schedules/"+id,Map.of("status","CANCELLED"),200);write(a,"/work-tasks/materialize",window,200);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and status='PLANNED'",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=?",Integer.class,a.farm())).isZero();
    }
    @Test void round2SchedulePatchCannotRewriteCompletedHistory() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);Actor w=worker(a);
        var b=schedule(s[0],f);b.put("assignedMembershipId",membership(w));
        String completed=write(a,"/feeding-schedules",b,201).path("id").asText();
        String actual=write(w,"/daily-feed-logs",log(s[0],f,completed),201).path("id").asText();
        var history=call(as(get("/work-tasks"),a),null,200).at("/items/0");
        patch(a,"/feeding-schedules/"+completed,Map.of("plannedQuantity",5),409);
        b.put("frequency","DAILY");b.put("startDate","2026-09-10");b.put("endDate","2026-09-12");
        String future=write(a,"/feeding-schedules",b,201).path("id").asText();
        write(a,"/work-tasks/materialize",Map.of("from","2026-09-10","to","2026-09-12"),200);
        patch(a,"/feeding-schedules/"+future,Map.of("scheduledTime","10:00:00"),200);
        assertThat(call(as(get("/work-tasks/"+history.path("id").asText()),a),null,200)).isEqualTo(history);
        assertThat(call(as(get("/daily-feed-logs/"+actual),a),null,200).path("quantityKg").decimalValue()).isEqualByComparingTo("20");
    }
    @Test void round2CreateKgDefaultsToOneAndFreezesActualKilograms() throws Exception {
        Actor a=owner();String[] s=scope(a);
        var type=write(a,"/feed-types",Map.of("name","Canonical","unit","kg","referencePrice",3),201);
        assertThat(type.path("kgPerUnit").decimalValue()).isEqualByComparingTo("1");
        var result=write(a,"/daily-feed-logs",log(s[0],type.path("id").asText(),null),201);
        assertThat(result.path("quantityKg").decimalValue()).isEqualByComparingTo("2");
        assertThat(result.path("costAmount").decimalValue()).isEqualByComparingTo("6");
        var explicit=write(a,"/feed-types",Map.of("name","Explicit","unit"," KG ","referencePrice",3,"kgPerUnit",1),201);
        assertThat(explicit.path("kgPerUnit").decimalValue()).isEqualByComparingTo("1");
        assertThat(write(a,"/daily-feed-logs",log(s[0],explicit.path("id").asText(),null),201).path("quantityKg").decimalValue()).isEqualByComparingTo("2");
    }
    @Test void round2CreateKgRejectsNonCanonicalFactorWithoutSideEffects() throws Exception {
        Actor a=owner();write(a,"/feed-types",Map.of("name","Invalid kg","unit","kg","referencePrice",3,"kgPerUnit",10),400);
        assertThat(jdbc.queryForObject("select count(*) from feed_types where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/feed-types'",Integer.class,a.farm())).isZero();
    }
    @Test void assigningFutureScheduleCreatesRequiredAssigneeTaskAndOwnerReplayNeedsCurrentRole() throws Exception {
        Actor a=owner();String[] s=scope(a);String f=feed(a);Actor w=worker(a);
        var b=schedule(s[0],f);b.put("startDate","2026-09-10");b.put("endDate","2026-09-10");
        String id=write(a,"/feeding-schedules",b,201).path("id").asText();
        assertThat(call(as(get("/work-tasks"),a),null,200).path("items").size()).isZero();
        patch(a,"/feeding-schedules/"+id,Map.of("assignedMembershipId",membership(w)),200);
        var tasks=call(as(get("/work-tasks"),w),null,200);
        assertThat(tasks.at("/items/0/assignedMembershipId").asText()).isEqualTo(membership(w).toString());
        var type=Map.of("name","Replay","unit","kg","referencePrice",1);
        call(as(post("/feed-types"),a).header("Idempotency-Key","owner-replay"),type,201);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where id=?",membership(a));
        call(as(post("/feed-types"),a).header("Idempotency-Key","owner-replay"),type,403);
    }
    @Test void assignedFeedScheduleTouchesFormerAndNewAssigneeScopes() throws Exception {
        Actor a=owner(),w=worker(a),next=worker(a);String[] s=scope(a);String f=feed(a);
        var request=schedule(s[0],f);request.put("startDate","2026-09-10");request.put("endDate","2026-09-10");
        UUID oldMembership=membership(w),newMembership=membership(next);
        request.put("assignedMembershipId",oldMembership);
        String id=write(a,"/feeding-schedules",request,201).path("id").asText();
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,oldMembership)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,newMembership)).isEqualTo(0L);

        patch(a,"/feeding-schedules/"+id,Map.of("assignedMembershipId",newMembership),200);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,oldMembership)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,newMembership)).isEqualTo(1L);
    }
    @Test void assignedCareScheduleTouchesFormerAndNewAssigneeScopes() throws Exception {
        Actor a=owner(),w=worker(a),next=worker(a);String[] s=scope(a);
        UUID oldMembership=membership(w),newMembership=membership(next);
        var request=new HashMap<String,Object>(Map.of("cattleId",s[1],"taskContent","Inspect skin",
                "scheduledAt","2026-09-10T09:00:00","priority","NORMAL","assignedMembershipId",oldMembership));
        String id=write(a,"/care-schedules",request,201).path("id").asText();
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,oldMembership)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,newMembership)).isEqualTo(0L);

        patch(a,"/care-schedules/"+id,Map.of("assignedMembershipId",newMembership),200);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,oldMembership)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,newMembership)).isEqualTo(1L);
    }
}
