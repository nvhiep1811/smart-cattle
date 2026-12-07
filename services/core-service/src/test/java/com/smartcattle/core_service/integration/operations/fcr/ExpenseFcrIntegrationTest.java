package com.smartcattle.core_service.integration.operations.fcr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.smartcattle.core_service.domain.operations.expense.SourceExpenseService;
import com.smartcattle.core_service.domain.operations.fcr.FcrRepository;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.flyway.default-schema=phase1d_finance_verify",
        "spring.jpa.properties.hibernate.default_schema=phase1d_finance_verify",
        "spring.datasource.hikari.schema=phase1d_finance_verify", "spring.data.redis.database=15"})
@AutoConfigureMockMvc
class ExpenseFcrIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SourceExpenseService sourceExpenses;
    record Actor(String token, UUID farm, UUID user) {}

    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_finance_verify");
        String n="finance_"+UUID.randomUUID().toString().replace("-","");
        var data=call(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;}),
                Map.of("username",n,"email",n+"@example.test","password","StrongPass!123","farmName",n),201);
        return new Actor(data.path("token").asText(),UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Actor a) {
        return r.header("Authorization","Bearer "+a.token()).header("X-Farm-Id",a.farm());
    }
    JsonNode call(MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        if(body!=null)r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor a,String route,Object body,int expected) throws Exception {
        return call(as(post(route),a).header("Idempotency-Key",UUID.randomUUID()),body,expected);
    }
    JsonNode read(Actor a,String route,int expected) throws Exception {return call(as(get(route),a),null,expected);}
    JsonNode change(Actor a,String route,Object body,int expected) throws Exception {
        return call(as(patch(route),a).header("Idempotency-Key",UUID.randomUUID()),body,expected);
    }
    Actor worker(Actor owner) throws Exception {
        Actor other=owner();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",UUID.randomUUID(),owner.farm(),other.user());
        return new Actor(other.token(),owner.farm(),other.user());
    }
    UUID membership(Actor a) {return jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?",UUID.class,a.farm(),a.user());}
    Map<String,Object> manual() {return new HashMap<>(Map.of("category","OTHER","amount",125,"incurredDate","2026-09-01","description","Transport fee"));}
    String cattle(Actor a) throws Exception {
        return write(a,"/cattle",Map.of("code","E"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01",
                "source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"),201).path("id").asText();
    }
    String barn(Actor a) throws Exception {return write(a,"/barns",Map.of("name","B"+UUID.randomUUID(),"capacity",100),201).path("id").asText();}
    String feedType(Actor a) throws Exception {return write(a,"/feed-types",Map.of("name","F"+UUID.randomUUID(),"unit","kg","referencePrice",2),201).path("id").asText();}
    JsonNode source(Actor a,String type,String id) throws Exception {
        var rows=read(a,"/expense-records?size=50",200).path("items");
        var matches=new ArrayList<JsonNode>();
        rows.forEach(row->{if(row.path("sourceType").asText().equals(type)&&row.path("sourceId").asText().equals(id))matches.add(row);});
        assertThat(matches).hasSize(1);return matches.getFirst();
    }
    @Test void expenseSourcesAreUniqueFrozenAndFeedVoidPropagates() throws Exception {
        Actor a=owner();cattle(a);String b=barn(a),f=feedType(a);
        var intake=read(a,"/expense-records?size=50",200).path("items");
        assertThat(intake.size()).isEqualTo(1);assertThat(intake.get(0).path("amount").decimalValue()).isEqualByComparingTo("1000");
        String log=write(a,"/daily-feed-logs",Map.of("barnId",b,"feedTypeId",f,"actualQuantity",3,"fedAt","2026-09-01T08:00:00"),201).path("id").asText();
        var first=source(a,"FEED",log);assertThat(first.path("amount").decimalValue()).isEqualByComparingTo("6");
        change(a,"/feed-types/"+f,Map.of("referencePrice",99,"confirmPriceJump",true),200);
        assertThat(source(a,"FEED",log)).isEqualTo(first);
        change(a,"/expense-records/"+first.path("id").asText(),Map.of("amount",0,"reason","Independent edit"),409);
        write(a,"/daily-feed-logs/"+log+"/void",Map.of("reason","Mistaken log"),200);
        assertThat(source(a,"FEED",log).path("status").asText()).isEqualTo("VOID");
        assertThat(read(a,"/expense-records/total?from=2026-01-01&to=2027-01-01",200).path("amount").decimalValue()).isEqualByComparingTo("1000");
    }
    @Test void expenseManualCorrectionsAuditReplayAndAfterSale() throws Exception {
        Actor a=owner();String c=cattle(a);jdbc.update("update cattle set status='SOLD' where id=?",UUID.fromString(c));
        var body=manual();body.put("cattleId",c);
        var first=call(as(post("/expense-records"),a).header("Idempotency-Key","manual-retry"),body,201);
        assertThat(call(as(post("/expense-records"),a).header("Idempotency-Key","manual-retry"),body,201)).isEqualTo(first);
        String path="/expense-records/"+first.path("id").asText();
        change(a,path,Map.of("amount",200),400);
        assertThat(change(a,path,Map.of("amount",200,"reason","Invoice corrected"),200).path("amount").decimalValue()).isEqualByComparingTo("200");
        write(a,path+"/void",Map.of("reason","Duplicate invoice"),200);
        assertThat(read(a,path,200).path("status").asText()).isEqualTo("VOID");
        change(a,path,Map.of("amount",300,"reason","Cannot reopen"),409);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_id=? and source_type='EXPENSE'",Integer.class,a.farm(),UUID.fromString(first.path("id").asText()))).isEqualTo(3);
    }
    @Test void expenseWorkerRequiresCurrentMatchingTaskAndCannotReadTotalsOrOthers() throws Exception {
        Actor a=owner(),w=worker(a),other=worker(a);String b=barn(a),f=feedType(a),wrong=barn(a);
        String schedule=write(a,"/feeding-schedules",Map.of("barnId",b,"feedTypeId",f,"plannedQuantity",10,"scheduledTime","08:00:00",
                "startDate","2026-09-01","endDate","2026-09-01","frequency","ONCE","assignedMembershipId",membership(w),"durationMinutes",30),201).path("id").asText();
        UUID task=jdbc.queryForObject("select id from work_tasks where farm_id=? and feeding_schedule_id=?",UUID.class,a.farm(),UUID.fromString(schedule));
        var body=manual();body.put("workTaskId",task);body.put("barnId",b);body.put("feedTypeId",f);
        String id=write(w,"/expense-records",body,201).path("id").asText();
        read(w,"/expense-records/"+id,200);read(other,"/expense-records/"+id,404);
        read(w,"/expense-records/total?from=2026-01-01&to=2027-01-01",403);
        write(w,"/expense-records/"+id+"/void",Map.of("reason","No permission"),403);
        change(w,"/expense-records/"+id,Map.of("amount",1,"reason","No permission"),403);
        body.put("barnId",wrong);write(w,"/expense-records",body,403);body.put("barnId",b);
        jdbc.update("update work_tasks set assigned_membership_id=? where id=?",membership(other),task);
        write(w,"/expense-records",body,403);
        assertThat(read(other,"/expense-records?size=50",200).path("items").findValuesAsText("id")).contains(id);
        assertThat(read(w,"/expense-records?size=50",200).path("items").findValuesAsText("id")).contains(id);
    }
    @Test void expenseReferencesScopesAndClientSourceForgeryAreRejected() throws Exception {
        Actor a=owner(),foreign=owner();var body=manual();body.put("cattleId",cattle(foreign));write(a,"/expense-records",body,404);
        body=manual();body.put("barnId",barn(a));body.put("cattleId",cattle(a));write(a,"/expense-records",body,400);
        body=manual();body.put("sourceType","INTAKE");body.put("sourceId",UUID.randomUUID());write(a,"/expense-records",body,400);
        body=manual();body.put("amount",-1);write(a,"/expense-records",body,400);
        read(a,"/expense-records?size=51",400);read(a,"/expense-records?page=-1",400);
    }
    @Test void expenseTreatmentUsesSnapshotAndSourceFailureRollsBack() throws Exception {
        Actor a=owner();String c=cattle(a);
        String m=write(a,"/medications",Map.of("name","Medication","dosageForm","solution","unit","ml","basicInstructions","Recorded instructions","withdrawalPeriodDays",7,"referencePrice",1.235),201).path("id").asText();
        var body=Map.of("cattleId",c,"conditionDescription","Observed condition","dosage","Recorded dosage","startedAt","2026-09-01T08:00:00","medicationId",m,"quantityUsed",3);
        String t=write(a,"/treatment-records",body,201).path("id").asText();
        assertThat(source(a,"TREATMENT",t).path("amount").decimalValue()).isEqualByComparingTo("3.71");
        change(a,"/medications/"+m,Map.of("referencePrice",999,"confirmPriceJump",true),200);
        assertThat(source(a,"TREATMENT",t).path("amount").decimalValue()).isEqualByComparingTo("3.71");
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_finance_verify");
        // NOT VALID preserves existing audit rows but still checks every new write.
        // Limit fault injection to this fixture's UUID farm; never affect other test farms.
        jdbc.execute("alter table phase1d_finance_verify.operations_audit_logs add constraint expense_test_failure check (farm_id <> '"+a.farm()+"'::uuid or source_type <> 'EXPENSE') not valid");
        try {write(a,"/treatment-records",body,409);} finally {jdbc.execute("alter table phase1d_finance_verify.operations_audit_logs drop constraint expense_test_failure");}
        assertThat(jdbc.queryForObject("select count(*) from treatment_records where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
    }
    @Test void ownerCanCreateManualExpense() throws Exception {
        Actor a=owner();
        var expense=write(a,"/expense-records",Map.of("category","OTHER","amount",125,"incurredDate","2026-09-01","description","Transport fee"),201);
        assertThat(expense.path("amount").decimalValue()).isEqualByComparingTo("125");
        assertThat(expense.path("sourceType").isNull()).isTrue();
    }
    @Test void expenseHistoryBlocksMistakenCattleDeletion() throws Exception {
        Actor a=owner();String c=cattle(a);var body=manual();body.put("cattleId",c);
        write(a,"/expense-records",body,201);
        call(as(delete("/cattle/"+c),a).header("Idempotency-Key",UUID.randomUUID()),null,409);
    }
    @Test void expenseSourceRetriesDoNotDuplicateOrRecostIntake() throws Exception {
        Actor a=owner();String c=cattle(a);
        UUID source=jdbc.queryForObject("select id from cattle_intake_records where farm_id=? and cattle_id=?",UUID.class,a.farm(),UUID.fromString(c));
        var first=source(a,"INTAKE",source.toString());
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            jdbc.queryForObject("select id from farms where id=? for update",UUID.class,a.farm());
            sourceExpenses.intake(a.farm(),UUID.fromString(c),a.user());
            sourceExpenses.intake(a.farm(),UUID.fromString(c),a.user());
        });
        assertThat(source(a,"INTAKE",source.toString())).isEqualTo(first);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='EXPENSE'",Integer.class,a.farm())).isEqualTo(1);
        assertThat(read(a,"/expense-records/total?from=2026-01-01&to=2027-01-01",200).path("amount").decimalValue()).isEqualByComparingTo("1000");
    }
    @Test void expenseMistakenIntakeDeletionVoidsCostAndReplayDoesNotDuplicateAudit() throws Exception {
        Actor a=owner();String c=cattle(a);
        UUID intake=jdbc.queryForObject("select id from cattle_intake_records where farm_id=? and cattle_id=?",UUID.class,a.farm(),UUID.fromString(c));
        String route="/cattle/"+c;
        var deleted=call(as(delete(route),a).header("Idempotency-Key","delete-mistake"),null,200);
        assertThat(call(as(delete(route),a).header("Idempotency-Key","delete-mistake"),null,200)).isEqualTo(deleted);
        var expense=source(a,"INTAKE",intake.toString());
        assertThat(expense.path("status").asText()).isEqualTo("VOID");
        assertThat(expense.path("amount").decimalValue()).isEqualByComparingTo("1000");
        assertThat(expense.path("voidedBy").asText()).isEqualTo(a.user().toString());
        assertThat(expense.path("voidReason").asText()).isNotBlank();
        assertThat(read(a,"/expense-records/total?from=2026-01-01&to=2027-01-01",200).path("amount").decimalValue()).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_id=? and action='VOID'",Integer.class,a.farm(),UUID.fromString(expense.path("id").asText()))).isEqualTo(1);
    }
    @Test void expenseV7BackfillPreservesHistoricalSnapshotsVoidsAndUniqueness() throws Exception {
        Actor a=owner();String c=cattle(a),deleted=cattle(a),b=barn(a),f=feedType(a);
        String active=write(a,"/daily-feed-logs",Map.of("barnId",b,"feedTypeId",f,"actualQuantity",3,"fedAt","2026-09-01T08:00:00"),201).path("id").asText();
        String voided=write(a,"/daily-feed-logs",Map.of("barnId",b,"feedTypeId",f,"actualQuantity",4,"fedAt","2026-09-01T09:00:00"),201).path("id").asText();
        write(a,"/daily-feed-logs/"+voided+"/void",Map.of("reason","Historical mistake"),200);
        String m=write(a,"/medications",Map.of("name","M","dosageForm","solution","unit","ml","basicInstructions","Recorded instructions","withdrawalPeriodDays",7,"referencePrice",1.235),201).path("id").asText();
        String t=write(a,"/treatment-records",Map.of("cattleId",c,"conditionDescription","Observed","dosage","Recorded","startedAt","2026-09-01T08:00:00","medicationId",m,"quantityUsed",3),201).path("id").asText();
        change(a,"/feed-types/"+f,Map.of("referencePrice",999,"confirmPriceJump",true),200);change(a,"/medications/"+m,Map.of("referencePrice",999,"confirmPriceJump",true),200);
        String sql=new ClassPathResource("db/migration/V7__expense_records.sql").getContentAsString(StandardCharsets.UTF_8);
        String backfill=sql.substring(sql.indexOf("WITH inserted AS"));
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_finance_verify");
        // Reconstruct this farm's pre-V7 source state; never recreate tables or modify Flyway history.
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            jdbc.queryForObject("select id from farms where id=? for update",UUID.class,a.farm());
            jdbc.update("delete from expense_records where farm_id=?",a.farm());
            jdbc.update("update cattle set deleted_at=now() where farm_id=? and id=?",a.farm(),UUID.fromString(deleted));
            jdbc.execute(backfill);
            jdbc.execute(backfill);
        });
        assertThat(read(a,"/expense-records?size=50",200).path("items").size()).isEqualTo(4);
        assertThat(source(a,"FEED",active).path("amount").decimalValue()).isEqualByComparingTo("6");
        var oldVoid=source(a,"FEED",voided);assertThat(oldVoid.path("status").asText()).isEqualTo("VOID");
        assertThat(oldVoid.path("voidReason").asText()).isEqualTo("Historical mistake");
        assertThat(source(a,"TREATMENT",t).path("amount").decimalValue()).isEqualByComparingTo("3.71");
        assertThat(read(a,"/expense-records/total?from=2026-01-01&to=2027-01-01",200).path("amount").decimalValue()).isEqualByComparingTo("1009.71");
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='EXPENSE' and action='BACKFILL'",Integer.class,a.farm())).isEqualTo(4);
    }
    @Test void expenseMistakenDeletionRollsBackWhenAuditFails() throws Exception {
        Actor a=owner();String c=cattle(a),route="/cattle/"+c;
        UUID intake=jdbc.queryForObject("select id from cattle_intake_records where farm_id=? and cattle_id=?",UUID.class,a.farm(),UUID.fromString(c));
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_finance_verify");
        jdbc.execute("alter table phase1d_finance_verify.operations_audit_logs add constraint expense_delete_failure check (farm_id <> '"+a.farm()+"'::uuid or source_type <> 'EXPENSE' or action <> 'VOID') not valid");
        try {call(as(delete(route),a).header("Idempotency-Key","delete-rollback"),null,409);}
        finally {jdbc.execute("alter table phase1d_finance_verify.operations_audit_logs drop constraint expense_delete_failure");}
        read(a,route,200);
        assertThat(source(a,"INTAKE",intake.toString()).path("status").asText()).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route=?",Integer.class,a.farm(),route)).isZero();
        call(as(delete(route),a).header("Idempotency-Key","delete-rollback"),null,200);
        assertThat(source(a,"INTAKE",intake.toString()).path("status").asText()).isEqualTo("VOID");
    }
    @Test void expenseIntakeFailureRollsBackCattleAndReceiptThenSameKeySucceeds() throws Exception {
        Actor a=owner();String route="/cattle";
        var body=Map.of("code","E"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01",
                "source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY");
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_finance_verify");
        jdbc.execute("alter table phase1d_finance_verify.operations_audit_logs add constraint expense_intake_failure check (farm_id <> '"+a.farm()+"'::uuid or source_type <> 'EXPENSE') not valid");
        try {call(as(post(route),a).header("Idempotency-Key","intake-rollback"),body,409);}
        finally {jdbc.execute("alter table phase1d_finance_verify.operations_audit_logs drop constraint expense_intake_failure");}
        assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/cattle'",Integer.class,a.farm())).isZero();
        var first=call(as(post(route),a).header("Idempotency-Key","intake-rollback"),body,201);
        assertThat(call(as(post(route),a).header("Idempotency-Key","intake-rollback"),body,201)).isEqualTo(first);
        assertThat(read(a,"/expense-records?size=50",200).path("items").size()).isEqualTo(1);
    }
    @Test void expenseAdministratorHasNoTenantBypass() throws Exception {
        Actor a=owner(),b=owner();jdbc.update("update users set platform_role='SUPER_ADMIN' where id=?",b.user());
        Actor foreign=new Actor(b.token(),a.farm(),b.user());
        write(foreign,"/expense-records",manual(),403);
        read(foreign,"/expense-records",403);
        read(foreign,"/expense-records/total?from=2026-01-01&to=2027-01-01",403);
    }
    @Test void unassignedWorkerCannotCreateManualExpense() throws Exception {
        Actor a=owner(),b=owner();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",UUID.randomUUID(),a.farm(),b.user());
        Actor worker=new Actor(b.token(),a.farm(),b.user());
        write(worker,"/expense-records",Map.of("category","OTHER","amount",125,"incurredDate","2026-09-01","description","Unassigned fee"),403);
    }
    @Test void fcrWithoutConfirmationIsNullAndExplainsWhy() throws Exception {
        Actor a=owner();
        var batch=write(a,"/production-batches",Map.of("name","Batch "+UUID.randomUUID(),"startDate","2026-01-01"),201);
        var result=call(as(get("/production-batches/"+batch.path("id").asText()+"/fcr")
                .param("from","2026-09-01T00:00:00").param("to","2026-09-02T00:00:00"),a),null,200);
        assertThat(result.path("fcr").isNull()).isTrue();
        assertThat(result.path("reasons").toString()).contains("FEED_NOT_CONFIRMED");
    }
    @Test void membershipTracksIntakeReassignmentAndDeletionWithoutInventedDates() throws Exception {
        assertThat(jdbc.queryForObject("select to_regclass('cattle_batch_memberships')::text",String.class)).isNotNull();
        Actor a=owner();String c=cattle(a);
        var initial=jdbc.queryForMap("select * from cattle_batch_memberships where farm_id=? and cattle_id=?",a.farm(),UUID.fromString(c));
        assertThat(initial.get("production_batch_id")).isNull();
        assertThat(initial.get("source")).isEqualTo("INTAKE");
        assertThat(initial.get("effective_from").toString()).startsWith("2026-01-01 00:00:00");
        var batch=write(a,"/production-batches",Map.of("name","History"+UUID.randomUUID(),"startDate","2026-01-01"),201).path("id").asText();
        change(a,"/cattle/"+c,Map.of("productionBatchId",batch),200);
        var rows=jdbc.queryForList("select * from cattle_batch_memberships where farm_id=? and cattle_id=? order by effective_from",a.farm(),UUID.fromString(c));
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("effective_to")).isEqualTo(rows.get(1).get("effective_from"));
        assertThat(rows.get(1).get("production_batch_id")).isEqualTo(UUID.fromString(batch));
        assertThat(rows.get(1).get("source")).isEqualTo("REASSIGN");
        call(as(delete("/cattle/"+c),a).header("Idempotency-Key",UUID.randomUUID()),null,200);
        assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where farm_id=? and cattle_id=? and effective_to is null",Integer.class,a.farm(),UUID.fromString(c))).isZero();
    }
    @Test void membershipRejectsOverlapAndForeignBatchAtDatabaseBoundary() throws Exception {
        assertThat(jdbc.queryForObject("select to_regclass('cattle_batch_memberships')::text",String.class)).isNotNull();
        Actor a=owner(),foreign=owner();String c=cattle(a);
        UUID foreignBatch=UUID.fromString(write(foreign,"/production-batches",Map.of("name","Other"+UUID.randomUUID(),"startDate","2026-01-01"),201).path("id").asText());
        assertThatThrownBy(()->jdbc.update("insert into cattle_batch_memberships(id,farm_id,cattle_id,effective_from,effective_to,source) values (?,?,?,'2026-02-01','2026-03-01','REASSIGN')",UUID.randomUUID(),a.farm(),UUID.fromString(c)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("insert into cattle_batch_memberships(id,farm_id,cattle_id,production_batch_id,effective_from,effective_to,source) values (?,?,?,?,'2025-01-01','2025-02-01','REASSIGN')",UUID.randomUUID(),a.farm(),UUID.fromString(c),foreignBatch))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void membershipReassignmentReplayDoesNotDuplicateHistory() throws Exception {
        Actor a=owner();String c=cattle(a);
        String batch=write(a,"/production-batches",Map.of("name","Replay"+UUID.randomUUID(),"startDate","2026-01-01"),201).path("id").asText();
        var body=Map.of("productionBatchId",batch);String route="/cattle/"+c;
        var first=call(as(patch(route),a).header("Idempotency-Key","batch-retry"),body,200);
        assertThat(call(as(patch(route),a).header("Idempotency-Key","batch-retry"),body,200)).isEqualTo(first);
        assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where farm_id=? and cattle_id=?",Integer.class,a.farm(),UUID.fromString(c))).isEqualTo(2);
    }
    @Test void membershipFailureRollsBackIntakeExpenseAndReceipt() throws Exception {
        Actor a=owner();
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_finance_verify");
        jdbc.execute("alter table phase1d_finance_verify.cattle_batch_memberships add constraint membership_test_failure check (farm_id <> '"+a.farm()+"'::uuid) not valid");
        try {
            write(a,"/cattle",Map.of("code","Blocked","breed","Brahman","sex","MALE","birthDate","2024-01-01",
                    "source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"),409);
        } finally {jdbc.execute("alter table phase1d_finance_verify.cattle_batch_memberships drop constraint membership_test_failure");}
        assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from expense_records where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?",Integer.class,a.farm())).isZero();
    }
    @Test void confirmationReplayDisclosesStaleStateAfterFeedAdditionAndVoid() throws Exception {
        Actor a=owner();String batch=write(a,"/production-batches",Map.of("name","Confirm"+UUID.randomUUID(),"startDate","2026-01-01"),201).path("id").asText();
        String route="/production-batches/"+batch+"/feed-completeness-confirmations",f=feedType(a);
        var body=Map.of("from","2026-09-01T00:00:00","to","2026-09-02T00:00:00","confirmed",true);
        var first=call(as(post(route),a).header("Idempotency-Key","attest"),body,201);
        assertThat(first.path("current").asBoolean()).isTrue();
        String log=write(a,"/daily-feed-logs",Map.of("productionBatchId",batch,"feedTypeId",f,"actualQuantity",100,"fedAt","2026-09-01T08:00:00"),201).path("id").asText();
        var stale=call(as(post(route),a).header("Idempotency-Key","attest"),body,201);
        assertThat(stale.path("id")).isEqualTo(first.path("id"));
        assertThat(stale.path("current").asBoolean()).isFalse();
        var renewed=call(as(post(route),a).header("Idempotency-Key","attest-new"),body,201);
        assertThat(renewed.path("current").asBoolean()).isTrue();
        assertThat(renewed.path("sourceRevision").asLong()).isGreaterThan(first.path("sourceRevision").asLong());
        write(a,"/daily-feed-logs/"+log+"/void",Map.of("reason","Wrong quantity"),200);
        assertThat(call(as(post(route),a).header("Idempotency-Key","attest-new"),body,201).path("current").asBoolean()).isFalse();
    }
    @Test void confirmationExcludesPeriodEndAndRejectsUnauthorizedOrInvalidRequests() throws Exception {
        Actor a=owner(),w=worker(a),foreign=owner();String batch=write(a,"/production-batches",Map.of("name","Period"+UUID.randomUUID(),"startDate","2026-01-01"),201).path("id").asText();
        String route="/production-batches/"+batch+"/feed-completeness-confirmations",f=feedType(a);
        var body=Map.of("from","2026-09-01T00:00:00","to","2026-09-02T00:00:00","confirmed",true);
        write(w,route,body,403);write(foreign,route,body,404);
        write(a,route,Map.of("from","2026-09-01T00:00:00","to","2026-09-02T00:00:00","confirmed",false),400);
        write(a,route,Map.of("from","2026-09-02T00:00:00","to","2026-09-01T00:00:00","confirmed",true),400);
        write(a,route,Map.of("from","2099-09-01T00:00:00","to","2099-09-02T00:00:00","confirmed",true),400);
        call(as(post(route),a).header("Idempotency-Key","period"),body,201);
        write(a,"/daily-feed-logs",Map.of("productionBatchId",batch,"feedTypeId",f,"actualQuantity",100,"fedAt","2026-09-02T00:00:00"),201);
        assertThat(call(as(post(route),a).header("Idempotency-Key","period"),body,201).path("current").asBoolean()).isTrue();
    }
    @Test void fcrUsesActualBatchEvidenceAndRechecksAfterMutation() throws Exception {
        Actor a=owner();String batch=write(a,"/production-batches",Map.of("name","FCR"+UUID.randomUUID(),"startDate","2026-01-01"),201).path("id").asText();
        var cattleBody=new HashMap<String,Object>(Map.of("code","F"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01",
                "source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"));
        cattleBody.put("productionBatchId",batch);
        String c=write(a,"/cattle",cattleBody,201).path("id").asText();
        write(a,"/cattle/"+c+"/growth-records",Map.of("measuredAt","2026-09-01T00:00:00","weightKg",200),201);
        write(a,"/cattle/"+c+"/growth-records",Map.of("measuredAt","2026-09-02T00:00:00","weightKg",220),201);
        String f=feedType(a),route="/production-batches/"+batch;
        write(a,"/daily-feed-logs",Map.of("productionBatchId",batch,"feedTypeId",f,"actualQuantity",100,"fedAt","2026-09-01T08:00:00"),201);
        var period=Map.of("from","2026-09-01T00:00:00","to","2026-09-02T00:00:00","confirmed",true);
        write(a,route+"/feed-completeness-confirmations",period,201);
        String query=route+"/fcr?from=2026-09-01T00:00:00&to=2026-09-02T00:00:00";
        var result=read(a,query,200);
        assertThat(result.path("fcr").decimalValue()).isEqualByComparingTo("5");
        assertThat(result.path("boundaries")).hasSize(1);
        assertThat(read(worker(a),query,200).path("fcr").decimalValue()).isEqualByComparingTo("5");
        read(owner(),query,404);
        String b=barn(a);
        write(a,"/daily-feed-logs",Map.of("barnId",b,"feedTypeId",f,"actualQuantity",500,"fedAt","2026-09-01T08:00:00"),201);
        assertThat(read(a,query,200).path("fcr").decimalValue()).isEqualByComparingTo("5");
        write(a,"/daily-feed-logs",Map.of("productionBatchId",batch,"feedTypeId",f,"actualQuantity",10,"fedAt","2026-09-01T09:00:00"),201);
        assertThat(read(a,query,200).path("reasons").toString()).contains("FEED_NOT_CONFIRMED");
    }
    record FcrFixture(Actor actor,String batch,String cattle,String query,Map<String,Object> period) {}
    FcrFixture fcrFixture() throws Exception {
        Actor a=owner();String batch=write(a,"/production-batches",Map.of("name","Edges"+UUID.randomUUID(),"startDate","2026-01-01"),201).path("id").asText();
        var body=new HashMap<String,Object>(Map.of("code","E"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01",
                "source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"));
        body.put("productionBatchId",batch);String c=write(a,"/cattle",body,201).path("id").asText();
        write(a,"/cattle/"+c+"/growth-records",Map.of("measuredAt","2026-09-01T00:00:00","weightKg",200),201);
        write(a,"/cattle/"+c+"/growth-records",Map.of("measuredAt","2026-09-02T00:00:00","weightKg",220),201);
        write(a,"/daily-feed-logs",Map.of("productionBatchId",batch,"feedTypeId",feedType(a),"actualQuantity",100,"fedAt","2026-09-01T08:00:00"),201);
        Map<String,Object> period=Map.of("from","2026-09-01T00:00:00","to","2026-09-02T00:00:00","confirmed",true);
        write(a,"/production-batches/"+batch+"/feed-completeness-confirmations",period,201);
        return new FcrFixture(a,batch,c,"/production-batches/"+batch+"/fcr?from=2026-09-01T00:00:00&to=2026-09-02T00:00:00",period);
    }
    // A weighing counts for its business day only: one on the next day is not the period's out-weight.
    @Test void fcrRechecksWeightsAndDoesNotUseAnotherDaysSample() throws Exception {
        var x=fcrFixture();
        jdbc.update("update growth_records set measured_at='2026-09-03 08:00:00' where farm_id=? and cattle_id=? and measured_at='2026-09-02 00:00:00'",x.actor().farm(),UUID.fromString(x.cattle()));
        var result=read(x.actor(),x.query(),200);
        assertThat(result.path("fcr").isNull()).isTrue();
        assertThat(result.path("reasons").toString()).contains("MISSING_BOUNDARY_WEIGHT");
        jdbc.update("update growth_records set measured_at='2026-09-02 09:30:00',weight_kg=190 where farm_id=? and cattle_id=? and measured_at='2026-09-03 08:00:00'",x.actor().farm(),UUID.fromString(x.cattle()));
        assertThat(read(x.actor(),x.query(),200).path("reasons").toString()).contains("NON_POSITIVE_GAIN");
    }
    @Test void fcrLegacyBatchBeforeCutoverAndChangedMembershipAreIneligible() throws Exception {
        var x=fcrFixture();
        // Simulate a pre-cutover batch within this fixture only, not the shared cutover marker.
        jdbc.update("update production_batches set created_at='2025-01-01T00:00:00Z' where farm_id=? and id=?",x.actor().farm(),UUID.fromString(x.batch()));
        assertThat(read(x.actor(),x.query(),200).path("reasons").toString()).contains("UNKNOWN_MEMBERSHIP_HISTORY");
        // Left the lot and came back inside the period: its gain cannot be split, unlike a plain join or exit.
        jdbc.update("update cattle_batch_memberships set effective_to='2026-09-01 10:00:00' where farm_id=? and cattle_id=?",x.actor().farm(),UUID.fromString(x.cattle()));
        jdbc.update("insert into cattle_batch_memberships(id,farm_id,cattle_id,production_batch_id,effective_from,source) values (?,?,?,?,'2026-09-01 12:00:00','REASSIGN')",
                UUID.randomUUID(),x.actor().farm(),UUID.fromString(x.cattle()),UUID.fromString(x.batch()));
        var result=read(x.actor(),x.query(),200);
        assertThat(result.path("fcr").isNull()).isTrue();
        assertThat(result.path("reasons").toString()).contains("MEMBERSHIP_CHANGED");
    }
    @Test void fcrRequiresScheduledOccurrencesAndConvertibleFeedEvenAfterConfirmation() throws Exception {
        var x=fcrFixture();Actor a=x.actor();
        write(a,"/feeding-schedules",Map.of("productionBatchId",x.batch(),"feedTypeId",feedType(a),"plannedQuantity",10,"scheduledTime","10:00:00",
                "startDate","2026-09-01","endDate","2026-09-01","frequency","ONCE","durationMinutes",30),201);
        assertThat(read(a,x.query(),200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        String unknown=write(a,"/feed-types",Map.of("name","Unconverted"+UUID.randomUUID(),"unit","sack","referencePrice",2),201).path("id").asText();
        write(a,"/daily-feed-logs",Map.of("productionBatchId",x.batch(),"feedTypeId",unknown,"actualQuantity",1,"fedAt","2026-09-01T11:00:00"),201);
        write(a,"/production-batches/"+x.batch()+"/feed-completeness-confirmations",x.period(),201);
        var result=read(a,x.query(),200);
        assertThat(result.path("fcr").isNull()).isTrue();
        assertThat(result.path("totalFeedKg").isNull()).isTrue();
        assertThat(result.path("reasons").toString()).contains("INCOMPATIBLE_FEED_UNIT");
    }
    @Test void cancellingFeedScheduleCannotEraseMissedHistoricalOccurrence() throws Exception {
        var x=fcrFixture();Actor a=x.actor();
        String schedule=write(a,"/feeding-schedules",Map.of("productionBatchId",x.batch(),"feedTypeId",feedType(a),"plannedQuantity",10,"scheduledTime","10:00:00",
                "startDate","2026-09-01","endDate","2026-09-01","frequency","ONCE","durationMinutes",30),201).path("id").asText();
        assertThat(read(a,x.query(),200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        change(a,"/feeding-schedules/"+schedule,Map.of("status","CANCELLED"),200);
        // Renewing the owner's confirmation must not erase missing historical evidence either.
        write(a,"/production-batches/"+x.batch()+"/feed-completeness-confirmations",x.period(),201);
        var result=read(a,x.query(),200);
        assertThat(result.path("fcr").isNull()).isTrue();
        assertThat(result.path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
    }
    @Test void fcrCancellationCutoffPreservesDueBoundaryButExcludesFutureOccurrences() throws Exception {
        var x=fcrFixture();Actor a=x.actor();
        String schedule=write(a,"/feeding-schedules",Map.of("productionBatchId",x.batch(),"feedTypeId",feedType(a),"plannedQuantity",10,"scheduledTime","10:00:00",
                "startDate","2026-09-01","endDate","2026-09-01","frequency","ONCE","durationMinutes",30),201).path("id").asText();
        var before=LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        change(a,"/feeding-schedules/"+schedule,Map.of("status","CANCELLED"),200);
        var persisted=jdbc.queryForObject("select cancellation_effective_at from feeding_schedules where farm_id=? and id=?",
                LocalDateTime.class,a.farm(),UUID.fromString(schedule));
        assertThat(persisted).isAfterOrEqualTo(before).isBeforeOrEqualTo(LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")));
        // Controlled historical fixture: cancellation immediately before the occurrence.
        jdbc.update("update feeding_schedules set cancellation_effective_at='2026-09-01 09:59:59' where farm_id=? and id=?",a.farm(),UUID.fromString(schedule));
        assertThat(read(a,x.query(),200).path("fcr").decimalValue()).isEqualByComparingTo("5.000000");
        jdbc.update("update feeding_schedules set cancellation_effective_at='2026-09-01 10:00:00' where farm_id=? and id=?",a.farm(),UUID.fromString(schedule));
        assertThat(read(a,x.query(),200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        // Legacy cancellation without trustworthy cutoff must not silently waive evidence.
        jdbc.update("update feeding_schedules set cancellation_effective_at=null where farm_id=? and id=?",a.farm(),UUID.fromString(schedule));
        assertThat(read(a,x.query(),200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
    }
    @ParameterizedTest
    @ValueSource(strings={"ONCE","DAILY"})
    void fcrPreservesLegacySchedulesWithoutTimePlan(String frequency) throws Exception {
        var x=fcrFixture();Actor a=x.actor();UUID schedule=UUID.randomUUID();String type=feedType(a);
        jdbc.update("""
                insert into feeding_schedules(id,farm_id,production_batch_id,feed_type_id,planned_quantity,
                    scheduled_time,start_date,end_date,frequency,status,created_by)
                values (?,?,?,?,10,'08:00:00','2026-09-01','2026-09-01',?,'PLANNED',?)
                """,schedule,a.farm(),UUID.fromString(x.batch()),UUID.fromString(type),frequency,a.user());
        assertThat(read(a,x.query(),200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        write(a,"/daily-feed-logs",Map.of("productionBatchId",x.batch(),"feedTypeId",type,"scheduleId",schedule,
                "occurrenceAt","2026-09-01T08:00:00","fedAt","2026-09-01T08:00:00","actualQuantity",10),201);
        write(a,"/production-batches/"+x.batch()+"/feed-completeness-confirmations",x.period(),201);
        var result=read(a,x.query(),200);
        assertThat(result.path("reasons")).isEmpty();
        assertThat(result.path("totalFeedKg").decimalValue()).isEqualByComparingTo("110");
        assertThat(result.path("fcr").decimalValue()).isEqualByComparingTo("5.5");
    }

    @Test @Transactional
    void fcrLegacyOnceWithNullEndDateDoesNotInventLaterOccurrences() throws Exception {
        var x=fcrFixture();Actor a=x.actor();String type=feedType(a);UUID schedule=UUID.randomUUID();
        // Current schema rejects ONCE/null-end. A transaction-local legacy table preserves that
        // old row shape without dropping real constraints or changing any persisted schema.
        jdbc.execute("""
                create temporary table feeding_schedules
                (like phase1d_finance_verify.feeding_schedules including defaults) on commit drop
                """);
        jdbc.update("""
                insert into feeding_schedules(id,farm_id,production_batch_id,feed_type_id,planned_quantity,
                    scheduled_time,start_date,end_date,frequency,status,created_by)
                values (?,?,?,?,10,'08:00:00','2026-09-01',null,'ONCE','PLANNED',?)
                """,schedule,a.farm(),UUID.fromString(x.batch()),UUID.fromString(type),a.user());
        var repository=new FcrRepository(jdbc);
        assertThat(repository.evidence(a.farm(),UUID.fromString(x.batch()),
                LocalDateTime.parse("2026-09-01T00:00:00"),LocalDateTime.parse("2026-09-02T00:00:00"))
                .occurrencesComplete()).isFalse();
        assertThat(repository.evidence(a.farm(),UUID.fromString(x.batch()),
                LocalDateTime.parse("2026-09-02T00:00:00"),LocalDateTime.parse("2026-09-03T00:00:00"))
                .occurrencesComplete()).isTrue();
    }

    record SplitFcrFixture(FcrFixture fcr,String first,String second,String feed) {}

    private SplitFcrFixture splitFcrFixture() throws Exception {
        var x=fcrFixture();Actor a=x.actor();String type=feedType(a);
        var request=Map.of("productionBatchId",x.batch(),"feedTypeId",type,"plannedQuantity",10,
                "scheduledTime","08:00:00","startDate","2026-09-01","endDate","2026-09-03",
                "frequency","DAILY","durationMinutes",30);
        String first=write(a,"/feeding-schedules",request,201).path("id").asText();
        String second=write(a,"/feeding-schedules",request,201).path("id").asText();
        UUID assignee=membership(worker(a));
        var grouped=write(a,"/work-tasks/execution-rounds",Map.of("feedingScheduleIds",List.of(first,second),
                "expectedPlanVersions",Map.of(first,1,second,1),"effectiveFrom","2026-09-01","assignedMembershipId",assignee),200);
        String round=grouped.path("round").path("id").asText();
        write(a,"/work-tasks/execution-rounds/"+round+"/split",Map.of("expectedVersion",1,"effectiveFrom","2026-09-02",
                "placements",List.of(
                        Map.of("feedingScheduleId",first,"expectedPlanVersion",2,"assignedMembershipId",assignee,"scheduledTime","09:00:00","durationMinutes",30),
                        Map.of("feedingScheduleId",second,"expectedPlanVersion",2,"assignedMembershipId",assignee,"scheduledTime","10:00:00","durationMinutes",30))),200);
        assertThat(jdbc.queryForObject("select scheduled_time::text from feeding_schedules where farm_id=? and id=?",
                String.class,a.farm(),UUID.fromString(first))).isEqualTo("09:00:00");
        assertThat(jdbc.queryForObject("""
                select count(*) from work_time_plan_history h join work_time_plans p on p.farm_id=h.farm_id and p.id=h.plan_id
                where h.farm_id=? and p.feeding_schedule_id in (?,?) and h.first_date<='2026-09-01'
                  and h.last_date>='2026-09-01' and h.start_time='08:00:00'
                """,Integer.class,a.farm(),UUID.fromString(first),UUID.fromString(second))).isEqualTo(2);
        return new SplitFcrFixture(x,first,second,type);
    }

    private Map<String,Object> scheduledFeed(SplitFcrFixture x,String schedule,String occurrence,int quantity) {
        return Map.of("productionBatchId",x.fcr().batch(),"feedTypeId",x.feed(),"scheduleId",schedule,
                "occurrenceAt",occurrence,"fedAt",occurrence,"actualQuantity",quantity);
    }

    @Test void fcrKeepsHistoryOutsideLatestSourceDateBounds() throws Exception {
        var x=splitFcrFixture();Actor a=x.fcr().actor();
        jdbc.update("""
                update feeding_schedules set start_date='2026-09-02',end_date='2026-09-02'
                where farm_id=? and id in (?,?)
                """,a.farm(),UUID.fromString(x.first()),UUID.fromString(x.second()));
        assertThat(read(a,x.fcr().query(),200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        write(a,"/daily-feed-logs",scheduledFeed(x,x.first(),"2026-09-01T08:00:00",10),201);
        write(a,"/daily-feed-logs",scheduledFeed(x,x.second(),"2026-09-01T08:00:00",20),201);
        write(a,"/production-batches/"+x.fcr().batch()+"/feed-completeness-confirmations",x.fcr().period(),201);
        assertThat(read(a,x.fcr().query(),200).path("fcr").decimalValue()).isEqualByComparingTo("6.5");
    }

    @Test void fcrDoesNotFallBackToSourceClockOutsideApprovedPlanCoverage() throws Exception {
        var x=splitFcrFixture();Actor a=x.fcr().actor();
        // The first source has history on Sep 1 and current coverage only on Sep 3: no Sep 2 rule.
        jdbc.update("""
                update work_time_plans set first_date='2026-09-03',effective_from='2026-09-03'
                where farm_id=? and feeding_schedule_id=?
                """,a.farm(),UUID.fromString(x.first()));
        write(a,"/cattle/"+x.fcr().cattle()+"/growth-records",Map.of("measuredAt","2026-09-03T00:00:00","weightKg",240),201);
        write(a,"/daily-feed-logs",scheduledFeed(x,x.second(),"2026-09-02T10:00:00",20),201);
        var period=Map.of("from","2026-09-02T00:00:00","to","2026-09-03T00:00:00","confirmed",true);
        String route="/production-batches/"+x.fcr().batch();
        write(a,route+"/feed-completeness-confirmations",period,201);
        var result=read(a,route+"/fcr?from=2026-09-02T00:00:00&to=2026-09-03T00:00:00",200);
        assertThat(result.path("reasons")).isEmpty();
        assertThat(result.path("totalFeedKg").decimalValue()).isEqualByComparingTo("20");
        assertThat(result.path("fcr").decimalValue()).isEqualByComparingTo("1");
    }

    @Test void fcrAcceptsHistoricalEightOClockLogsAfterFutureEffectiveRoundSplit() throws Exception {
        var x=splitFcrFixture();Actor a=x.fcr().actor();
        write(a,"/daily-feed-logs",scheduledFeed(x,x.first(),"2026-09-01T08:00:00",10),201);
        write(a,"/daily-feed-logs",scheduledFeed(x,x.second(),"2026-09-01T08:00:00",20),201);
        write(a,"/production-batches/"+x.fcr().batch()+"/feed-completeness-confirmations",x.fcr().period(),201);
        var result=read(a,x.fcr().query(),200);
        assertThat(result.path("reasons")).isEmpty();
        assertThat(result.path("totalFeedKg").decimalValue()).isEqualByComparingTo("130");
        assertThat(result.path("fcr").decimalValue()).isEqualByComparingTo("6.5");
    }

    @Test void fcrSplitRequiresNewClockOnlyFromEffectiveDayWithoutInflatingFeed() throws Exception {
        var x=splitFcrFixture();Actor a=x.fcr().actor();
        String route="/production-batches/"+x.fcr().batch();
        write(a,"/cattle/"+x.fcr().cattle()+"/growth-records",Map.of("measuredAt","2026-09-03T00:00:00","weightKg",240),201);
        var period=Map.of("from","2026-09-02T00:00:00","to","2026-09-03T00:00:00","confirmed",true);
        write(a,route+"/feed-completeness-confirmations",period,201);
        String query=route+"/fcr?from=2026-09-02T00:00:00&to=2026-09-03T00:00:00";
        assertThat(read(a,query,200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        write(a,"/daily-feed-logs",scheduledFeed(x,x.first(),"2026-09-02T08:00:00",999),400);
        write(a,"/daily-feed-logs",scheduledFeed(x,x.first(),"2026-09-02T09:00:00",10),201);
        assertThat(read(a,query,200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        write(a,"/daily-feed-logs",scheduledFeed(x,x.second(),"2026-09-02T10:00:00",20),201);
        write(a,route+"/feed-completeness-confirmations",period,201);
        var result=read(a,query,200);
        assertThat(result.path("reasons")).isEmpty();
        assertThat(result.path("totalFeedKg").decimalValue()).isEqualByComparingTo("30");
        assertThat(result.path("fcr").decimalValue()).isEqualByComparingTo("1.5");
        // [from,to) must use historical history as well, not the newly published source clock.
        write(a,"/daily-feed-logs",scheduledFeed(x,x.first(),"2026-09-01T08:00:00",10),201);
        write(a,"/daily-feed-logs",scheduledFeed(x,x.second(),"2026-09-01T08:00:00",20),201);
        write(a,route+"/feed-completeness-confirmations",x.fcr().period(),201);
        assertThat(read(a,x.fcr().query(),200).path("fcr").decimalValue()).isEqualByComparingTo("6.5");
    }

    @Test void fcrCancellationCutoffUsesHistoricalClockAfterRoundSplit() throws Exception {
        var x=splitFcrFixture();Actor a=x.fcr().actor();
        change(a,"/feeding-schedules/"+x.first(),Map.of("status","CANCELLED"),200);
        change(a,"/feeding-schedules/"+x.second(),Map.of("status","CANCELLED"),200);
        // Fixture-local cutoff falls after the old 08:00 occurrence, before the latest 09:00 clock.
        jdbc.update("update feeding_schedules set cancellation_effective_at='2026-09-01 08:30:00' where farm_id=? and id=?",
                a.farm(),UUID.fromString(x.first()));
        jdbc.update("update feeding_schedules set cancellation_effective_at='2026-09-01 07:59:59' where farm_id=? and id=?",
                a.farm(),UUID.fromString(x.second()));
        var result=read(a,x.fcr().query(),200);
        assertThat(result.path("fcr").isNull()).isTrue();
        assertThat(result.path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        jdbc.update("update feeding_schedules set cancellation_effective_at='2026-09-01 08:00:00' where farm_id=? and id=?",
                a.farm(),UUID.fromString(x.first()));
        assertThat(read(a,x.fcr().query(),200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
        jdbc.update("update feeding_schedules set cancellation_effective_at='2026-09-01 07:59:59' where farm_id=? and id=?",
                a.farm(),UUID.fromString(x.first()));
        assertThat(read(a,x.fcr().query(),200).path("fcr").decimalValue()).isEqualByComparingTo("5");
        jdbc.update("update feeding_schedules set cancellation_effective_at=null where farm_id=? and id=?",
                a.farm(),UUID.fromString(x.first()));
        assertThat(read(a,x.fcr().query(),200).path("reasons").toString()).contains("INCOMPLETE_SCHEDULE_OCCURRENCES");
    }

    @Test void feedAdditionRollsBackIfConfirmationInvalidationFails() throws Exception { invalidationRollback(false); }
    @Test void feedVoidRollsBackIfConfirmationInvalidationFails() throws Exception { invalidationRollback(true); }

    private void invalidationRollback(boolean voiding) throws Exception {
        var x=fcrFixture();Actor a=x.actor();
        String log=jdbc.queryForObject("select id::text from daily_feed_logs where farm_id=?",String.class,a.farm());
        String type=feedType(a),route=voiding?"/daily-feed-logs/"+log+"/void":"/daily-feed-logs";
        Object body=voiding?Map.of("reason","Correct mistaken feeding"):
                Map.of("productionBatchId",x.batch(),"feedTypeId",type,"actualQuantity",10,"fedAt","2026-09-01T09:00:00");
        String key="invalidation-failure";
        var before=financialSnapshot(a);
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase1d_finance_verify");
        jdbc.execute("alter table phase1d_finance_verify.feed_completeness_confirmations add constraint invalidation_test_failure check (farm_id <> '"+a.farm()+"'::uuid or invalidated_at is null) not valid");
        try {call(as(post(route),a).header("Idempotency-Key",key),body,409);}
        finally {jdbc.execute("alter table phase1d_finance_verify.feed_completeness_confirmations drop constraint invalidation_test_failure");}
        assertThat(financialSnapshot(a)).isEqualTo(before);
        var success=call(as(post(route),a).header("Idempotency-Key",key),body,voiding?200:201);
        var after=financialSnapshot(a);
        assertThat(call(as(post(route),a).header("Idempotency-Key",key),body,voiding?200:201)).isEqualTo(success);
        assertThat(financialSnapshot(a)).isEqualTo(after);
        assertThat(read(a,x.query(),200).path("reasons").toString()).contains("FEED_NOT_CONFIRMED");
    }

    private Map<String,String> financialSnapshot(Actor a) {
        var result=new HashMap<String,String>();
        for(String table:List.of("daily_feed_logs","expense_records","batch_feed_revisions","feed_completeness_confirmations","operations_audit_logs","cattle_command_receipts"))
            result.put(table,jdbc.queryForObject("select coalesce(jsonb_agg(row_to_json(t)::jsonb order by row_to_json(t)::text),'[]'::jsonb)::text from "+table+" t where farm_id=?",String.class,a.farm()));
        return result;
    }

    @Test void confirmationBeforeConcurrentFeedAdditionBecomesStale() throws Exception { concurrentConfirmation(false,true); }
    @Test void confirmationAfterConcurrentFeedAdditionSeesNewRevision() throws Exception { concurrentConfirmation(false,false); }
    @Test void confirmationBeforeConcurrentFeedVoidBecomesStale() throws Exception { concurrentConfirmation(true,true); }
    @Test void confirmationAfterConcurrentFeedVoidSeesNewRevision() throws Exception { concurrentConfirmation(true,false); }

    private void concurrentConfirmation(boolean voiding,boolean confirmationFirst) throws Exception {
        var x=fcrFixture();Actor a=x.actor();
        String log=jdbc.queryForObject("select id::text from daily_feed_logs where farm_id=?",String.class,a.farm());
        String type=feedType(a),confirmRoute="/production-batches/"+x.batch()+"/feed-completeness-confirmations";
        Callable<JsonNode> confirm=()->call(as(post(confirmRoute),a).header("Idempotency-Key","concurrent-confirm"),x.period(),201);
        Callable<JsonNode> mutate=()->voiding?
                write(a,"/daily-feed-logs/"+log+"/void",Map.of("reason","Concurrent correction"),200):
                write(a,"/daily-feed-logs",Map.of("productionBatchId",x.batch(),"feedTypeId",type,"actualQuantity",10,"fedAt","2026-09-01T09:00:00"),201);
        var held=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var secondStarted=new CountDownLatch(1);
        var firstPid=new AtomicInteger();
        var secondPid=new AtomicInteger();
        try(var pool=Executors.newFixedThreadPool(2)) {
            var first=pool.submit(()->new TransactionTemplate(transactions).execute(tx->{
                firstPid.set(jdbc.queryForObject("select pg_backend_pid()",Integer.class));
                try {
                    JsonNode response=(confirmationFirst?confirm:mutate).call();held.countDown();
                    if(!release.await(15,TimeUnit.SECONDS))throw new IllegalStateException("Release timed out");
                    return response;
                } catch(Exception e){throw new IllegalStateException(e);}
            }));
            try {
                assertThat(held.await(15,TimeUnit.SECONDS)).isTrue();
                var second=pool.submit(()->new TransactionTemplate(transactions).execute(tx->{
                    secondPid.set(jdbc.queryForObject("select pg_backend_pid()",Integer.class));secondStarted.countDown();
                    try {return (confirmationFirst?mutate:confirm).call();}catch(Exception e){throw new IllegalStateException(e);}
                }));
                assertThat(secondStarted.await(10,TimeUnit.SECONDS)).isTrue();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                boolean blocked=false;
                while(System.nanoTime()<deadline&&!second.isDone()) {
                    blocked=Boolean.TRUE.equals(jdbc.queryForObject("select ?=any(pg_blocking_pids(?))",Boolean.class,firstPid.get(),secondPid.get()));
                    if(blocked)break;
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                }
                assertThat(blocked).as("Second API transaction must actually wait on first farm transaction").isTrue();
                release.countDown();
                JsonNode firstResult=first.get(15,TimeUnit.SECONDS);
                JsonNode secondResult=second.get(15,TimeUnit.SECONDS);
                JsonNode confirmation=confirmationFirst?firstResult:secondResult;
                var replay=confirm.call();
                assertThat(replay.path("id")).isEqualTo(confirmation.path("id"));
                assertThat(replay.path("current").asBoolean()).isEqualTo(!confirmationFirst);
                long revision=jdbc.queryForObject("select revision from batch_feed_revisions where farm_id=? and production_batch_id=?",Long.class,a.farm(),UUID.fromString(x.batch()));
                assertThat(replay.path("sourceRevision").asLong()).isEqualTo(confirmationFirst?revision-1:revision);
            } finally {release.countDown();}
        }
    }

    @Test void membershipConcurrentOverlappingInsertCannotCommitTwice() throws Exception {
        Actor a=owner();UUID c=UUID.fromString(cattle(a));
        var inserted=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var attempting=new CountDownLatch(1);
        String sql="insert into cattle_batch_memberships(id,farm_id,cattle_id,effective_from,effective_to,source) values (?,?,?,'2025-01-01','2025-02-01','REASSIGN')";
        try(var pool=Executors.newFixedThreadPool(2)) {
            var first=pool.submit(()->new TransactionTemplate(transactions).execute(tx->{
                jdbc.update(sql,UUID.randomUUID(),a.farm(),c);inserted.countDown();
                try {if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Test release timed out");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                return true;
            }));
            try {
                assertThat(inserted.await(10,TimeUnit.SECONDS)).isTrue();
                var second=pool.submit(()->{attempting.countDown();return jdbc.update(sql,UUID.randomUUID(),a.farm(),c);});
                assertThat(attempting.await(5,TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(()->second.get(200,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                release.countDown();
                assertThat(first.get(10,TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(()->second.get(10,TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(DataIntegrityViolationException.class);
            } finally {release.countDown();}
        }
        assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where farm_id=? and cattle_id=? and effective_from='2025-01-01'",Integer.class,a.farm(),c)).isEqualTo(1);
    }
}
