package com.smartcattle.core_service.integration.operations.health;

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
import org.springframework.dao.DataIntegrityViolationException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

@SpringBootTest(properties={"spring.flyway.default-schema=phase1d_health_verify",
        "spring.jpa.properties.hibernate.default_schema=phase1d_health_verify", "spring.datasource.hikari.schema=phase1d_health_verify"})
@AutoConfigureMockMvc
class HealthVaccinationIntegrationTest {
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
        assertThat(jdbc.queryForObject("select current_database()",String.class)).isEqualTo("smartcattle_test");
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_health_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for(Actor a:owners) {
                jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?",a.farm());
                for(String t:List.of("work_time_slots","work_time_plan_history","work_time_plans","work_execution_rounds"))jdbc.update("delete from "+t+" where farm_id=?",a.farm());
                for(String t:List.of("notification_deliveries","notifications","notification_events","feed_completeness_confirmations","batch_feed_revisions","cattle_batch_memberships","expense_records","operations_audit_logs","work_tasks","vaccination_records","vaccination_targets","vaccination_schedules",
                        "treatment_records","health_records","medications","care_records","care_schedules","daily_feed_logs","feeding_schedules","feed_types",
                        "cattle_command_receipts","cattle_audit_logs","growth_records","cattle_movement_records","cattle_intake_records","cattle","barns","production_batches","farm_subscriptions","farm_memberships")) {
                    if(Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null",Boolean.class,"phase1d_health_verify."+t)))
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
        String n="health_"+UUID.randomUUID().toString().replace("-","");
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
    JsonNode write(Actor a,String path,Object body,int code) throws Exception {return call(as(post(path),a).header("Idempotency-Key",UUID.randomUUID()),body,code);}
    JsonNode change(Actor a,String path,Object body,int code) throws Exception {
        if(path.matches("/vaccination-schedules/[^/]+") && body instanceof Map<?,?> input
                && input.keySet().stream().anyMatch(k->List.of("scheduledDate","assignedMembershipId").contains(k)) && input.get("assignedMembershipId")!=null) {
            var fixture=new HashMap<Object,Object>(input);fixture.put("expectedTimePlanVersion",read(a,path).path("timePlanVersion").asLong());body=fixture;
        }
        return call(as(patch(path),a).header("Idempotency-Key",UUID.randomUUID()),body,code);
    }
    JsonNode read(Actor a,String path) throws Exception {return call(as(get(path),a),null,200);}
    String cattle(Actor a,String barn) throws Exception {
        var c=new HashMap<String,Object>(Map.of("code","C"+UUID.randomUUID().toString().substring(0,8),"breed","Brahman","sex","MALE","birthDate","2024-01-01","source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"));
        if(barn!=null)c.put("barnId",barn);
        return write(a,"/cattle",c,201).path("id").asText();
    }
    String barn(Actor a) throws Exception {return write(a,"/barns",Map.of("name","B"+UUID.randomUUID(),"capacity",1000),201).path("id").asText();}
    Map<String,Object> medication() {return new HashMap<>(Map.of("name","Medication","dosageForm","solution","unit","ml","basicInstructions","As supplied by vet","withdrawalPeriodDays",7,"referencePrice",1.235));}
    String med(Actor a) throws Exception {return write(a,"/medications",medication(),201).path("id").asText();}
    Map<String,Object> health(String c) {return new HashMap<>(Map.of("cattleId",c,"observedAt","2026-01-02T08:00:00","symptoms","Skin change","severity","MILD","followUp","Observe again"));}
    Map<String,Object> treatment(String c) {return new HashMap<>(Map.of("cattleId",c,"conditionDescription","User reported condition","dosage","Recorded dosage","startedAt","2026-01-02T09:00:00","result","Observed improvement"));}
    Map<String,Object> schedule(String c) {return new HashMap<>(Map.of("targetScope","CATTLE","cattleIds",List.of(c),"vaccineName","Vaccine A","preventedDisease","Disease A","plannedDosage","2 ml","scheduledDate","2026-01-02","scheduledTime","09:00:00","durationMinutes",30));}
    Map<String,Object> actual(String c) {return new HashMap<>(Map.of("cattleId",c,"vaccineName","Vaccine A","dosage","2 ml","vaccinatedAt","2026-01-02T10:00:00","vaccineLot","LOT-1","reaction","None"));}
    String schedule(Actor a,String c,Actor assigned) throws Exception {
        var b=schedule(c);if(assigned!=null)b.put("assignedMembershipId",membership(assigned));
        return write(a,"/vaccination-schedules",b,201).path("id").asText();
    }
    JsonNode targets(Actor a,String s) throws Exception {return read(a,"/vaccination-schedules/"+s+"/targets");}
    Map<String,Object> linked(Actor a,String c,String s) throws Exception {
        var b=actual(c);b.put("scheduleId",s);b.put("targetId",targets(a,s).at("/items/0/id").asText());return b;
    }
    @Test void rulingsSeverityNullPatchReopenAndSkipTransitions() throws Exception {
        Actor a=owner(),w=worker(a);String c=cattle(a,null),c2=cattle(a,null);
        for(String severity:List.of("MILD","MODERATE","SEVERE")) {
            var h=health(c);h.put("severity",severity);write(a,"/health-records",h,201);
        }
        var invalid=health(c);invalid.put("severity","DIAGNOSIS");write(a,"/health-records",invalid,400);
        String s=schedule(a,c,w);var b=linked(a,c,s);String targetPath="/vaccination-schedules/"+s+"/targets/"+b.get("targetId");
        var nullPatch=new HashMap<String,Object>();nullPatch.put("assignedMembershipId",null);
        assertThat(change(a,"/vaccination-schedules/"+s,nullPatch,200).path("assignedMembershipId").asText()).isEqualTo(membership(w).toString());
        change(w,targetPath,Map.of("status","SKIPPED","reason","Not needed yet"),200);
        write(w,"/vaccination-records",b,409);
        change(w,targetPath,Map.of("status","PENDING"),200);
        change(w,targetPath,Map.of("status","POSTPONED","reason","Delayed"),200);
        var actual=write(w,"/vaccination-records",b,201);
        var completed=targets(a,s).at("/items/0");var task=read(w,"/work-tasks").at("/items/0");
        change(a,"/vaccination-schedules/"+s,Map.of("cattleIds",List.of(c,c2)),200);
        assertThat(read(w,"/work-tasks/"+task.path("id").asText()).path("status").asText()).isEqualTo("PLANNED");
        assertThat(read(a,"/vaccination-schedules/"+s).path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(read(w,"/vaccination-records/"+actual.path("id").asText())).isEqualTo(actual);
        assertThat(targets(a,s).path("items")).filteredOn(row -> row.path("id").equals(completed.path("id"))).containsExactly(completed);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='WORK_TASK' and action='VACCINATION_PROGRESS'",Integer.class,a.farm())).isPositive();
    }
    @Test void medicationCreationAndOwnerOnlyWrites() throws Exception {
        Actor a=owner(),w=worker(a);String id=med(a);
        assertThat(read(w,"/medications/"+id).path("withdrawalPeriodDays").asInt()).isEqualTo(7);
        write(w,"/medications",medication(),403);change(w,"/medications/"+id,Map.of("referencePrice",2),403);
        change(a,"/medications/"+id,Map.of("withdrawalPeriodDays",-1),400);
        change(a,"/medications/"+id,Map.of("name","  "),400);
    }
    @Test void observationsEnforceFarmActiveAndIntakeTime() throws Exception {
        Actor a=owner(),foreign=owner();String c=cattle(a,null),other=cattle(foreign,null);
        write(a,"/health-records",health(other),404);
        var b=health(c);b.put("observedAt","2025-12-31T23:59:59");write(a,"/health-records",b,400);
        b.put("observedAt","2099-01-01T00:00:00");write(a,"/health-records",b,400);
        jdbc.update("update cattle set status='SOLD' where id=?",UUID.fromString(c));write(a,"/health-records",health(c),409);
    }
    @Test void treatmentSnapshotsAndRoundingSurviveCatalogEdits() throws Exception {
        Actor a=owner(),w=worker(a);String c=cattle(a,null),m=med(a);
        String h=write(w,"/health-records",health(c),201).path("id").asText();
        var b=treatment(c);b.put("healthRecordId",h);b.put("medicationId",m);b.put("quantityUsed",3);
        var result=write(w,"/treatment-records",b,201);
        assertThat(result.path("unitPrice").decimalValue()).isEqualByComparingTo("1.235");
        assertThat(result.path("costAmount").decimalValue()).isEqualByComparingTo("3.71");
        change(a,"/medications/"+m,Map.of("name","Changed","unit","bottle","referencePrice",99,"withdrawalPeriodDays",99),200);
        assertThat(read(w,"/treatment-records/"+result.path("id").asText())).isEqualTo(result);
        assertThat(result.path("medicationName").asText()).isEqualTo("Medication");
        assertThat(result.path("medicationUnit").asText()).isEqualTo("ml");
        assertThat(result.path("withdrawalPeriodDays").asInt()).isEqualTo(7);
        assertThat(write(w,"/treatment-records",treatment(c),201).path("costAmount").isNull()).isTrue();
    }
    @Test void treatmentLinksQuantitiesAndDatesAreValidated() throws Exception {
        Actor a=owner(),f=owner();String c=cattle(a,null),c2=cattle(a,null),m=med(a),foreign=med(f);
        String h=write(a,"/health-records",health(c2),201).path("id").asText();
        var b=treatment(c);b.put("healthRecordId",h);write(a,"/treatment-records",b,400);
        b.remove("healthRecordId");b.put("medicationId",foreign);b.put("quantityUsed",2);write(a,"/treatment-records",b,404);
        b.put("medicationId",m);b.put("quantityUsed",0);write(a,"/treatment-records",b,400);
        b.put("quantityUsed",2);b.put("endedAt","2026-01-02T08:00:00");write(a,"/treatment-records",b,400);
        b.remove("endedAt");b.put("unitPrice",-1);write(a,"/treatment-records",b,400);
        b.remove("unitPrice");change(a,"/medications/"+m,Map.of("status","INACTIVE"),200);write(a,"/treatment-records",b,409);
        b.remove("medicationId");b.put("unitPrice",2);write(a,"/treatment-records",b,400);
    }
    @Test void snapshotDoesNotFollowNewCattleOrMovementUntilOwnerRefresh() throws Exception {
        Actor a=owner(),w=worker(a);String barn=barn(a),other=barn(a),c=cattle(a,barn);
        var b=schedule(c);b.remove("cattleIds");b.put("targetScope","BARN");b.put("barnId",barn);b.put("assignedMembershipId",membership(w));
        String s=write(a,"/vaccination-schedules",b,201).path("id").asText();String target=targets(a,s).at("/items/0/id").asText();
        String added=cattle(a,barn);
        write(a,"/cattle/"+c+"/movements",Map.of("toBarnId",other,"movedAt","2026-01-02T09:00:00","reason","Move"),201);
        assertThat(targets(a,s).at("/page/totalElements").asInt()).isEqualTo(1);
        change(w,"/vaccination-schedules/"+s,Map.of("refreshTargets",true,"removalReason","Moved"),403);
        change(a,"/vaccination-schedules/"+s,Map.of("refreshTargets",true,"removalReason","Moved"),200);
        var rows=targets(a,s).path("items");assertThat(rows.findValuesAsText("cattleId")).containsExactlyInAnyOrder(c,added);
        assertThat(rows.findValuesAsText("id")).contains(target);
        assertThat(rows.findValuesAsText("status")).containsExactlyInAnyOrder("SKIPPED","PENDING");
    }
    @Test void completedTargetsSurviveRefreshAndVaccineDefinitionCannotChange() throws Exception {
        Actor a=owner();String c=cattle(a,null),c2=cattle(a,null),s=schedule(a,c,null);
        var b=linked(a,c,s);write(a,"/vaccination-records",b,201);
        var original=targets(a,s).at("/items/0");
        change(a,"/vaccination-schedules/"+s,Map.of("vaccineName","Other"),409);
        change(a,"/vaccination-schedules/"+s,Map.of("cattleIds",List.of(c2),"removalReason","Revised group"),200);
        var rows=targets(a,s).path("items");assertThat(rows.findValuesAsText("cattleId")).containsExactlyInAnyOrder(c,c2);
        assertThat(rows.findValuesAsText("status")).containsExactlyInAnyOrder("COMPLETED","PENDING");
        assertThat(rows.findValuesAsText("id")).contains(original.path("id").asText());
        change(a,"/vaccination-schedules/"+s+"/targets/"+b.get("targetId"),Map.of("status","PENDING"),409);
    }
    @Test void assignedWorkerOnlyScheduleReadsActionsAndDirectActualMember() throws Exception {
        Actor a=owner(),w=worker(a),other=worker(a);String c=cattle(a,null),s=schedule(a,c,w),s2=schedule(a,c,other);
        assertThat(read(w,"/vaccination-schedules?size=1").at("/page/totalElements").asInt()).isEqualTo(1);
        call(as(get("/vaccination-schedules/"+s2),w),null,404);call(as(get("/vaccination-schedules/"+s2+"/targets"),w),null,404);
        var b=linked(a,c,s);write(other,"/vaccination-records",b,403);write(other,"/vaccination-records",actual(c),201);
        write(w,"/vaccination-schedules",schedule(c),403);write(w,"/vaccination-records",b,201);
        var task=read(w,"/work-tasks").at("/items/0");
        assertThat(task.path("vaccinationScheduleId").asText()).isEqualTo(s);assertThat(task.path("status").asText()).isEqualTo("COMPLETED");
    }
    @Test void targetReasonsCancellationAndDerivedCompletion() throws Exception {
        Actor a=owner();String c=cattle(a,null),s=schedule(a,c,null),t=targets(a,s).at("/items/0/id").asText();String path="/vaccination-schedules/"+s+"/targets/"+t;
        change(a,path,Map.of("status","POSTPONED","reason"," "),400);change(a,path,Map.of("status","COMPLETED"),400);
        change(a,path,Map.of("status","POSTPONED","reason","Awaiting supplies"),200);
        assertThat(read(a,"/vaccination-schedules/"+s).path("status").asText()).isNotEqualTo("COMPLETED");
        change(a,path,Map.of("status","SKIPPED","reason","Not performed"),200);
        assertThat(read(a,"/vaccination-schedules/"+s).path("status").asText()).isEqualTo("COMPLETED");
        change(a,"/vaccination-schedules/"+s,Map.of("status","COMPLETED"),400);
        String cancelled=schedule(a,c,null);var b=linked(a,c,cancelled);
        change(a,"/vaccination-schedules/"+cancelled,Map.of("status","CANCELLED"),200);write(a,"/vaccination-records",b,409);
    }
    @Test void duplicateTargetAndReceiptReplayAreAtomic() throws Exception {
        Actor a=owner(),w=worker(a);String c=cattle(a,null),s=schedule(a,c,w);var b=linked(a,c,s);
        var first=call(as(post("/vaccination-records"),w).header("Idempotency-Key","retry"),b,201);
        assertThat(call(as(post("/vaccination-records"),w).header("Idempotency-Key","retry"),b,201)).isEqualTo(first);
        write(w,"/vaccination-records",b,409);
        assertThat(jdbc.queryForObject("select count(*) from vaccination_records where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/vaccination-records'",Integer.class,a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='VACCINATION_RECORD'",Integer.class,a.farm())).isEqualTo(1);
    }
    @Test void vaccinationPairForeignInactiveAndDatesAreValidated() throws Exception {
        Actor a=owner(),f=owner();String c=cattle(a,null),c2=cattle(a,null),s=schedule(a,c,null);var b=linked(a,c,s);
        b.put("cattleId",c2);write(a,"/vaccination-records",b,400);b.put("cattleId",c);
        b.put("vaccinatedAt","2025-12-31T23:59:59");write(a,"/vaccination-records",b,400);
        b.put("vaccinatedAt","2099-01-01T00:00:00");write(a,"/vaccination-records",b,400);
        b=linked(a,c,s);b.put("vaccineName","Wrong vaccine");write(a,"/vaccination-records",b,400);
        b=linked(a,c,s);b.remove("targetId");write(a,"/vaccination-records",b,400);
        b=linked(a,c,s);b.put("scheduleId",schedule(f,cattle(f,null),null));write(a,"/vaccination-records",b,404);
        jdbc.update("update cattle set status='EXITED' where id=?",UUID.fromString(c));write(a,"/vaccination-records",linked(a,c,s),409);
    }
    @Test void invalidScopesAndAssigneesDoNotCreatePartialSchedules() throws Exception {
        Actor a=owner(),f=owner(),w=worker(a);String c=cattle(a,null);var b=schedule(c);
        b.put("cattleIds",List.of(c,c));write(a,"/vaccination-schedules",b,400);
        b.put("cattleIds",Collections.nCopies(501,c));write(a,"/vaccination-schedules",b,400);
        b.put("cattleIds",List.of(cattle(f,null)));write(a,"/vaccination-schedules",b,404);
        b=schedule(c);b.put("assignedMembershipId",membership(f));write(a,"/vaccination-schedules",b,404);
        jdbc.update("update farm_memberships set status='DISABLED' where id=?",membership(w));b.put("assignedMembershipId",membership(w));write(a,"/vaccination-schedules",b,409);
        b=schedule(c);b.remove("cattleIds");b.put("targetScope","BARN");b.put("barnId",barn(a));write(a,"/vaccination-schedules",b,409);
        assertThat(jdbc.queryForObject("select count(*) from vaccination_schedules where farm_id=?",Integer.class,a.farm())).isZero();
    }
    @Test void allListsBoundedAndSameFarmDetailsHidden() throws Exception {
        Actor a=owner(),f=owner();String c=cattle(a,null),m=med(a),s=schedule(a,c,null);
        String h=write(a,"/health-records",health(c),201).path("id").asText(),t=write(a,"/treatment-records",treatment(c),201).path("id").asText(),v=write(a,"/vaccination-records",actual(c),201).path("id").asText();
        for(String path:List.of("/medications","/health-records","/treatment-records","/vaccination-records","/vaccination-schedules","/vaccination-schedules/"+s+"/targets")) {
            call(as(get(path).param("size","51"),a),null,400);call(as(get(path).param("page","-1"),a),null,400);
            assertThat(read(a,path).path("items").isArray()).isTrue();
        }
        for(String path:List.of("/medications/"+m,"/health-records/"+h,"/treatment-records/"+t,"/vaccination-records/"+v,"/vaccination-schedules/"+s))call(as(get(path),f),null,404);
    }
    @Test void eachPerCattleHistoryBlocksMistakenProfileDeletion() throws Exception {
        Actor a=owner();
        for(String kind:List.of("health","treatment","target","actual")) {
            String c=cattle(a,null);
            switch(kind) {
                case "health" -> write(a,"/health-records",health(c),201);
                case "treatment" -> write(a,"/treatment-records",treatment(c),201);
                case "target" -> schedule(a,c,null);
                case "actual" -> write(a,"/vaccination-records",actual(c),201);
            }
            call(as(delete("/cattle/"+c),a).header("Idempotency-Key",UUID.randomUUID()),null,409);
        }
    }
    @Test void expandedFarmSnapshotPagesAndDoesNotFollowLaterCattle() throws Exception {
        Actor a=owner(),w=worker(a);String first=cattle(a,null);
        for(int i=0;i<50;i++)cattle(a,null);
        var request=schedule(first);request.remove("cattleIds");request.put("targetScope","FARM");request.put("assignedMembershipId",membership(w));
        String s=write(a,"/vaccination-schedules",request,201).path("id").asText();
        String path="/vaccination-schedules/"+s+"/targets?size=50";
        var page0=read(w,path);var page1=read(w,path+"&page=1");
        assertThat(page0.at("/page/totalElements").asInt()).isEqualTo(51);
        assertThat(page0.path("items").size()).isEqualTo(50);assertThat(page1.path("items").size()).isEqualTo(1);
        assertThat(page0.path("items").findValuesAsText("id")).doesNotContain(page1.at("/items/0/id").asText());
        cattle(a,null);assertThat(read(w,path).at("/page/totalElements").asInt()).isEqualTo(51);
        change(a,"/vaccination-schedules/"+s,Map.of("refreshTargets",true),200);
        assertThat(read(w,path).at("/page/totalElements").asInt()).isEqualTo(52);
    }
    @Test void reassignmentMovesVisibilityAndRejectsInactiveTargetsAtomically() throws Exception {
        Actor a=owner(),w=worker(a),next=worker(a);String c=cattle(a,null),s=schedule(a,c,w);
        String task=read(w,"/work-tasks").at("/items/0/id").asText();
        change(a,"/vaccination-schedules/"+s,Map.of("assignedMembershipId",membership(next)),200);
        call(as(get("/vaccination-schedules/"+s),w),null,404);
        assertThat(read(w,"/work-tasks").at("/page/totalElements").asInt()).isZero();
        assertThat(read(next,"/work-tasks/"+task).path("assignedMembershipId").asText()).isEqualTo(membership(next).toString());
        jdbc.update("update cattle set status='SOLD' where id=?",UUID.fromString(c));
        change(a,"/vaccination-schedules/"+s,Map.of("assignedMembershipId",membership(w)),409);
        assertThat(read(next,"/vaccination-schedules/"+s).path("assignedMembershipId").asText()).isEqualTo(membership(next).toString());
    }
    @Test void assignedVaccinationScheduleTouchesFormerAndNewAssigneeScopes() throws Exception {
        Actor a=owner(),w=worker(a),next=worker(a);String c=cattle(a,null),s=schedule(a,c,w);
        UUID oldMembership=membership(w),newMembership=membership(next);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,oldMembership)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,newMembership)).isEqualTo(0L);

        change(a,"/vaccination-schedules/"+s,Map.of("assignedMembershipId",newMembership),200);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,oldMembership)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,newMembership)).isEqualTo(1L);
    }
    @Test void compositeForeignKeysRejectCrossFarmAndWrongCattleReferences() throws Exception {
        Actor a=owner(),f=owner();String c=cattle(a,null),c2=cattle(a,null),m=med(a),foreign=med(f);
        String h=write(a,"/health-records",health(c2),201).path("id").asText();
        var body=treatment(c);body.put("medicationId",m);body.put("quantityUsed",2);
        UUID t=UUID.fromString(write(a,"/treatment-records",body,201).path("id").asText());
        assertThatThrownBy(()->jdbc.update("update treatment_records set medication_id=? where id=?",UUID.fromString(foreign),t))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("update treatment_records set health_record_id=? where id=?",UUID.fromString(h),t))
                .isInstanceOf(DataIntegrityViolationException.class);
        String s=schedule(a,c,null);var linked=linked(a,c,s);
        UUID v=UUID.fromString(write(a,"/vaccination-records",linked,201).path("id").asText());
        assertThatThrownBy(()->jdbc.update("update vaccination_records set cattle_id=? where id=?",UUID.fromString(c2),v))
                .isInstanceOf(DataIntegrityViolationException.class);
        Actor w=worker(a);String assigned=schedule(a,c,w),fs=schedule(f,cattle(f,null),null);
        UUID work=jdbc.queryForObject("select id from work_tasks where vaccination_schedule_id=?",UUID.class,UUID.fromString(assigned));
        assertThatThrownBy(()->jdbc.update("update work_tasks set vaccination_schedule_id=? where id=?",UUID.fromString(fs),work))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("update work_tasks set vaccination_schedule_id=null where id=?",work))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void medicationSnapshotCostCannotBeNullAtDatabaseBoundary() throws Exception {
        Actor a=owner();String c=cattle(a,null),m=med(a);var body=treatment(c);body.put("medicationId",m);body.put("quantityUsed",2);
        UUID t=UUID.fromString(write(a,"/treatment-records",body,201).path("id").asText());
        assertThatThrownBy(()->jdbc.update("update treatment_records set cost_amount=null where id=?",t))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void skippedCannotBecomePostponedWithoutExplicitPending() throws Exception {
        Actor a=owner(),w=worker(a);String c=cattle(a,null),s=schedule(a,c,w);var actual=linked(a,c,s);
        String path="/vaccination-schedules/"+s+"/targets/"+actual.get("targetId");
        change(w,path,Map.of("status","SKIPPED","reason","Not needed"),200);
        var beforeTargets=targets(a,s);var beforeSchedule=read(a,"/vaccination-schedules/"+s);
        var beforeWork=read(a,"/work-tasks");
        long audits=jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=?",Long.class,a.farm());
        long receipts=jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?",Long.class,a.farm());
        change(w,path,Map.of("status","POSTPONED","reason","Try later"),409);
        assertThat(targets(a,s)).isEqualTo(beforeTargets);
        assertThat(read(a,"/vaccination-schedules/"+s)).isEqualTo(beforeSchedule);
        assertThat(read(a,"/work-tasks")).isEqualTo(beforeWork);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=?",Long.class,a.farm())).isEqualTo(audits);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?",Long.class,a.farm())).isEqualTo(receipts);
        write(w,"/vaccination-records",actual,409);
        change(w,path,Map.of("status","PENDING"),200);
        change(w,path,Map.of("status","POSTPONED","reason","Supplies delayed"),200);
        write(w,"/vaccination-records",actual,201);
    }
    @Test void ownerCanCancelWithInactiveRetainedAssigneeWithoutRewritingHistory() throws Exception {
        for(boolean disableUser:List.of(false,true)) {
            Actor a=owner(),w=worker(a);String c=cattle(a,null),s=schedule(a,c,w);
            UUID assignee=membership(w);var beforeTargets=targets(a,s);
            var task=read(a,"/work-tasks").at("/items/0");
            if(disableUser)jdbc.update("update users set enabled=false where id=?",w.user());
            else jdbc.update("update farm_memberships set status='DISABLED' where id=?",assignee);
            String path="/vaccination-schedules/"+s;
            var request=Map.of("status","CANCELLED");
            var cancelled=call(as(patch(path),a).header("Idempotency-Key","cancel-inactive"),request,200);
            assertThat(cancelled.path("status").asText()).isEqualTo("CANCELLED");
            assertThat(cancelled.path("assignedMembershipId").asText()).isEqualTo(assignee.toString());
            var afterWork=read(a,"/work-tasks/"+task.path("id").asText());
            assertThat(afterWork.path("status").asText()).isEqualTo("CANCELLED");
            assertThat(afterWork.path("assignedMembershipId")).isEqualTo(task.path("assignedMembershipId"));
            assertThat(targets(a,s)).isEqualTo(beforeTargets);
            assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_id=? and action='VACCINATION_PROGRESS'",Integer.class,a.farm(),UUID.fromString(task.path("id").asText()))).isEqualTo(1);
            assertThat(call(as(patch(path),a).header("Idempotency-Key","cancel-inactive"),request,200)).isEqualTo(cancelled);
            assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route=? and command_key='cancel-inactive'",Integer.class,a.farm(),path)).isEqualTo(1);
            var newSchedule=schedule(c);newSchedule.put("assignedMembershipId",assignee);
            write(a,"/vaccination-schedules",newSchedule,409);
            write(a,"/vaccination-records",linked(a,c,s),409);
        }
    }
    @Test void forcedLateAuditFailureRollsBackActualTargetTaskAndReceipt() throws Exception {
        Actor a=owner(),w=worker(a);String c=cattle(a,null),s=schedule(a,c,w);var b=linked(a,c,s);
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_health_verify");
        // A fixture-scoped database constraint forces failure after domain writes, without production mocks.
        jdbc.execute("alter table phase1d_health_verify.operations_audit_logs add constraint health_test_failure check (farm_id <> '"+a.farm()+"'::uuid or source_type <> 'VACCINATION_RECORD') NOT VALID");
        try {write(w,"/vaccination-records",b,409);} finally {jdbc.execute("alter table phase1d_health_verify.operations_audit_logs drop constraint health_test_failure");}
        assertThat(jdbc.queryForObject("select count(*) from vaccination_records where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(targets(a,s).at("/items/0/status").asText()).isEqualTo("PENDING");
        assertThat(read(w,"/work-tasks").at("/items/0/status").asText()).isEqualTo("PLANNED");
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/vaccination-records'",Integer.class,a.farm())).isZero();
        write(w,"/vaccination-records",b,201);
    }
}
