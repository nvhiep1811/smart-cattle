package com.smartcattle.core_service.integration.sales;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.smartcattle.core_service.domain.sales.service.SalePreviewRetentionService;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.dao.DataIntegrityViolationException;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(properties="spring.data.redis.database=15")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SaleTransactionIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired SalePreviewRetentionService previewRetention;
    @MockitoSpyBean DataSource dataSource;
    record Actor(String token,UUID farm,UUID user) {}
    @Test void previewReadsDoNotGrowPerAnimalAtOneHundredCattle() throws Exception {
        Actor actor = owner();
        var lines = new ArrayList<Map<String,Object>>();
        for (int index=0; index<100; index++) lines.add(line(cattle(actor)));
        AtomicInteger reads = countPreparedReadsOnCurrentThread();
        preview(actor, List.of(lines.getFirst()));
        int singleReads = reads.getAndSet(0);
        JsonNode hundred = preview(actor, lines);
        int hundredReads = reads.get();
        assertThat(hundred.path("cattleCount").asInt()).isEqualTo(100);
        assertThat(hundred.path("totalAmount").decimalValue()).isEqualByComparingTo("2551077506.00");
        System.out.printf("SALE_PREVIEW_READS rows=1 statements=%d rows=100 statements=%d%n", singleReads, hundredReads);
        assertThat(hundredReads).as("Real JDBC SELECT preparations must not grow per animal")
                .isLessThanOrEqualTo(singleReads + 4);
    }

    private AtomicInteger countPreparedReadsOnCurrentThread() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        long ownerThread = Thread.currentThread().threadId();
        doAnswer(call -> {
            Connection connection = (Connection) call.callRealMethod();
            return Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        if (Thread.currentThread().threadId()==ownerThread && method.getName().equals("prepareStatement")
                                && args[0] instanceof String sql && sql.stripLeading().toLowerCase(Locale.ROOT).startsWith("select")) reads.incrementAndGet();
                        try { return method.invoke(connection,args); }
                        catch (InvocationTargetException failure) { throw failure.getCause(); }
                    });
        }).when(dataSource).getConnection();
        return reads;
    }

    @Test void linkedPlanPreviewReadsDoNotGrowPerAnimalAtOneHundredCattle() throws Exception {
        Actor actor = owner();
        var ids = new ArrayList<String>();
        for (int index=0; index<100; index++) ids.add(cattle(actor));
        JsonNode linkedPlan = plan(actor, ids.toArray(String[]::new));
        var lines = new ArrayList<Map<String,Object>>();
        for (JsonNode item : linkedPlan.path("items")) {
            var row = line(item.path("cattleId").asText());
            row.put("salePlanItemId", item.path("id").asText());
            lines.add(row);
        }
        assertThat(lines).hasSize(100);
        AtomicInteger reads = countPreparedReadsOnCurrentThread();
        preview(actor, List.of(lines.getFirst()));
        int singleReads = reads.getAndSet(0);
        JsonNode hundred = preview(actor, lines);
        int hundredReads = reads.get();
        assertThat(hundred.path("cattleCount").asInt()).isEqualTo(100);
        assertThat(hundred.path("totalAmount").decimalValue()).isEqualByComparingTo("2551077506.00");
        for (JsonNode item : hundred.path("items")) assertThat(item.path("planVersion").asLong(-1)).isZero();
        System.out.printf("SALE_LINKED_PREVIEW_READS rows=1 statements=%d rows=100 statements=%d%n", singleReads, hundredReads);
        assertThat(hundredReads).as("Linked plan reads must also be batched")
                .isLessThanOrEqualTo(singleReads + 4);
    }
    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_database()",String.class)).isEqualTo("smartcattle_test");
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).matches("agent_quota_it_[a-f0-9]{32}");
        String n="sale_"+UUID.randomUUID().toString().replace("-","");
        var data=call(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;}),
                Map.of("username",n,"email",n+"@example.test","password","StrongPass!123","farmName",n),201);
        return new Actor(data.path("token").asText(),UUID.fromString(data.at("/user/memberships/0/farmId").asText()),UUID.fromString(data.at("/user/id").asText()));
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Actor a) {return r.header("Authorization","Bearer "+a.token()).header("X-Farm-Id",a.farm());}
    JsonNode call(MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        if(body!=null)r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor a,String path,Object body,int expected) throws Exception {return call(as(post(path),a).header("Idempotency-Key",UUID.randomUUID()),body,expected);}
    JsonNode read(Actor a,String path,int expected) throws Exception {return call(as(get(path),a),null,expected);}
    String cattle(Actor a) throws Exception {
        return write(a,"/cattle",Map.of("code","T"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01",
                "source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"),201).path("id").asText();
    }
    Map<String,Object> line(String c) {return new HashMap<>(Map.of("cattleId",c,"actualWeightKg",300.125,"pricePerKg",85000.50));}
    Map<String,Object> draft(List<Map<String,Object>> rows) {return new HashMap<>(Map.of("soldAt","2026-09-01T10:00:00","items",rows));}
    JsonNode preview(Actor a,List<Map<String,Object>> rows) throws Exception {return write(a,"/sale-transactions/preview",draft(rows),201);}
    JsonNode confirm(Actor a,JsonNode p,int expected) throws Exception {return write(a,"/sale-transactions/confirm",Map.of("previewId",p.path("id").asText()),expected);}
    String state(String c) {return jdbc.queryForObject("select status from cattle where id=?",String.class,UUID.fromString(c));}

    @Test void previewDoesNotSellAndConfirmAtomicallyRecordsActualValuesAndBusinessTime() throws Exception {
        Actor a=owner();String c=cattle(a);var p=preview(a,List.of(line(c)));
        assertThat(p.path("totalAmount").decimalValue()).isEqualByComparingTo("25510775.06");
        assertThat(state(c)).isEqualTo("ACTIVE");
        var result=confirm(a,p,201);
        assertThat(result.path("totalAmount").decimalValue()).isEqualByComparingTo("25510775.06");
        assertThat(result.path("cattleCount").asInt()).isEqualTo(1);
        assertThat(state(c)).isEqualTo("SOLD");
        assertThat(jdbc.queryForObject("select payload is null from sale_previews where id=?",Boolean.class,
                UUID.fromString(p.path("id").asText()))).isTrue();
        assertThat(jdbc.queryForObject("select sale_transaction_id from sale_previews where id=?",UUID.class,
                UUID.fromString(p.path("id").asText()))).isEqualTo(UUID.fromString(result.path("id").asText()));
        assertThat(jdbc.queryForObject("select effective_to from cattle_batch_memberships where farm_id=? and cattle_id=?",LocalDateTime.class,a.farm(),UUID.fromString(c)))
                .isEqualTo(LocalDateTime.parse("2026-09-01T10:00:00"));
        assertThat(jdbc.queryForObject("select count(*) from cattle_exit_records where cattle_id=?",Integer.class,UUID.fromString(c))).isZero();
        assertThat(read(a,"/sale-transactions/"+result.path("id").asText(),200)).isEqualTo(result);
        assertThat(read(a,"/sale-transactions",200).at("/page/totalElements").asLong()).isEqualTo(1);
    }
    @Test void replayAndAnotherPreviewCannotSellTheSameCattleTwice() throws Exception {
        Actor a=owner();String c=cattle(a);var p=preview(a,List.of(line(c)));var other=preview(a,List.of(line(c)));
        var first=confirm(a,p,201);assertThat(confirm(a,p,201)).isEqualTo(first);confirm(a,other,409);
        assertThat(jdbc.queryForObject("select count(*) from sale_transactions where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
    }
    @Test void invalidInputsAndTemporalConflictsAreRejectedBeforePreview() throws Exception {
        Actor a=owner();String c=cattle(a);var row=line(c);
        row.put("pricePerKg",0);write(a,"/sale-transactions/preview",draft(List.of(row)),400);
        row=line(c);row.put("actualWeightKg",0);write(a,"/sale-transactions/preview",draft(List.of(row)),400);
        write(a,"/sale-transactions/preview",draft(List.of(line(c),line(c))),400);
        var body=draft(List.of(line(c)));body.put("soldAt","2025-12-31T10:00:00");write(a,"/sale-transactions/preview",body,400);
        body.put("soldAt","2099-01-01T00:00:00");write(a,"/sale-transactions/preview",body,400);
        jdbc.update("insert into growth_records(id,farm_id,cattle_id,measured_at,weight_kg,created_by) values (?,?,?,'2026-09-02',250,?)",UUID.randomUUID(),a.farm(),UUID.fromString(c),a.user());
        write(a,"/sale-transactions/preview",draft(List.of(line(c))),409);
    }
    @Test void confirmationRechecksNewEventsAndDoesNotPartiallySell() throws Exception {
        Actor a=owner();String c=cattle(a),d=cattle(a);var p=preview(a,List.of(line(c),line(d)));
        jdbc.update("insert into health_records(id,farm_id,cattle_id,observed_at,symptoms,severity,created_by) values (?,?,?,'2026-09-02','Check','MILD',?)",UUID.randomUUID(),a.farm(),UUID.fromString(d),a.user());
        confirm(a,p,409);assertThat(state(c)).isEqualTo("ACTIVE");assertThat(state(d)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from sale_transactions where farm_id=?",Integer.class,a.farm())).isZero();
    }
    @Test void scrubbedPreviewReplayNeverCreatesOrExtendsAPreviewEvenAfterTombstonePurge() throws Exception {
        Actor a=owner();String c=cattle(a);var body=draft(List.of(line(c)));
        String key="expired-preview";
        var first=call(as(post("/sale-transactions/preview"),a).header("Idempotency-Key",key),body,201);
        assertThat(call(as(post("/sale-transactions/preview"),a).header("Idempotency-Key",key),body,201)).isEqualTo(first);
        UUID previewId=UUID.fromString(first.path("id").asText());
        jdbc.update("update sale_previews set expires_at=now()-interval '1 minute' where id=?",previewId);
        previewRetention.reconcileNow();
        mvc.perform(as(post("/sale-transactions/preview"),a).header("Idempotency-Key",key)
                .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_REPLAY_EXPIRED"));
        assertThat(jdbc.queryForObject("select response is null and response_redacted_at is not null from cattle_command_receipts "
                +"where farm_id=? and route='/sale-transactions/preview' and command_key=?",Boolean.class,a.farm(),key)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from sale_previews where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
        jdbc.update("update sale_previews set tombstone_expires_at=now()-interval '1 second' where id=?",previewId);
        previewRetention.reconcileNow();
        mvc.perform(as(post("/sale-transactions/preview"),a).header("Idempotency-Key",key)
                .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_REPLAY_EXPIRED"));
        assertThat(jdbc.queryForObject("select count(*) from sale_previews where farm_id=?",Integer.class,a.farm())).isZero();
        jdbc.update("update farm_memberships set status='DISABLED' where farm_id=? and user_id=?",a.farm(),a.user());
        call(as(post("/sale-transactions/preview"),a).header("Idempotency-Key",key),body,403);
    }
    @Test void legacyNullPreviewReceiptCannotReexecuteBeforeNinetyDayRetention() throws Exception {
        Actor a=owner();var body=draft(List.of(line(cattle(a))));String key="legacy-preview";
        var first=call(as(post("/sale-transactions/preview"),a).header("Idempotency-Key",key),body,201);
        jdbc.update("update sale_previews set payload=null,expires_at=now()-interval '1 minute',"
                +"tombstone_expires_at=now()+interval '30 days' where id=?",UUID.fromString(first.path("id").asText()));
        jdbc.update("update cattle_command_receipts set response=null,response_redacted_at=null "
                +"where farm_id=? and route='/sale-transactions/preview' and command_key=?",a.farm(),key);
        mvc.perform(as(post("/sale-transactions/preview"),a).header("Idempotency-Key",key)
                .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_REPLAY_EXPIRED"));
        assertThat(jdbc.queryForObject("select count(*) from sale_previews where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
    }
    @Test void consumedPreviewIsTombstonedWithoutBreakingConfirmationReconstruction() throws Exception {
        Actor a=owner();var body=draft(List.of(line(cattle(a))));String previewKey="consumed-preview",confirmKey="saved-sale";
        var preview=call(as(post("/sale-transactions/preview"),a).header("Idempotency-Key",previewKey),body,201);
        var confirmation=Map.of("previewId",preview.path("id").asText());
        var sale=call(as(post("/sale-transactions/confirm"),a).header("Idempotency-Key",confirmKey),confirmation,201);
        assertThat(jdbc.queryForObject("select response is null and response_redacted_at is not null from cattle_command_receipts "
                +"where farm_id=? and route='/sale-transactions/preview' and command_key=?",Boolean.class,a.farm(),previewKey)).isTrue();
        mvc.perform(as(post("/sale-transactions/preview"),a).header("Idempotency-Key",previewKey)
                .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_REPLAY_EXPIRED"));
        assertThat(call(as(post("/sale-transactions/confirm"),a).header("Idempotency-Key",confirmKey),confirmation,201)).isEqualTo(sale);
        assertThat(jdbc.queryForObject("select count(*) from sale_transactions where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
    }
    @Test void expiredPreviewAndForgedConfirmationAreRejected() throws Exception {
        Actor a=owner();var p=preview(a,List.of(line(cattle(a))));
        write(a,"/sale-transactions/confirm",Map.of("previewId",p.path("id").asText(),"totalAmount",1),400);
        UUID previewId=UUID.fromString(p.path("id").asText());
        jdbc.update("update sale_previews set expires_at=now()-interval '1 minute' where id=?",previewId);
        confirm(a,p,409);
        previewRetention.reconcileNow();
        assertThat(jdbc.queryForObject("select payload is null from sale_previews where id=?",Boolean.class,previewId)).isTrue();
        assertThat(jdbc.queryForObject("select tombstone_expires_at > now()+interval '29 days' from sale_previews where id=?",
                Boolean.class,previewId)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and method='POST' "
                + "and route='/sale-transactions/preview' and response->>'id'=?",Integer.class,a.farm(),previewId.toString())).isZero();
        jdbc.update("update sale_previews set tombstone_expires_at=now()-interval '1 second' where id=?",previewId);
        previewRetention.reconcileNow();
        try {
            assertThat(jdbc.queryForObject("select count(*) from sale_previews where id=?",Integer.class,previewId)).isZero();
        } catch (AssertionError failure) {
            // Metadata only: never include preview payloads, receipts, credentials or SQL text.
            try {
                failure.addSuppressed(new IllegalStateException("Purge diagnostics: preview="
                        + jdbc.queryForList("select payload is null as scrubbed,sale_transaction_id is null as unlinked,"
                        + "tombstone_expires_at,clock_timestamp() as db_now from sale_previews where id=?",previewId)
                        + "; pending=" + jdbc.queryForObject("select count(*) from sale_previews where payload is null "
                        + "and sale_transaction_id is null and tombstone_expires_at<=clock_timestamp()",Long.class)
                        + "; relationLocks=" + jdbc.queryForList("select mode,granted,count(*) as total from pg_locks "
                        + "where relation='sale_previews'::regclass group by mode,granted")));
            } catch (RuntimeException diagnosticsFailure) {
                failure.addSuppressed(new IllegalStateException("Purge diagnostics unavailable: "
                        + diagnosticsFailure.getClass().getSimpleName()));
            }
            throw failure;
        }
    }
    @Test void tenantRoleAndCreatorBindingsAreEnforced() throws Exception {
        Actor a=owner(),b=owner();String c=cattle(a);var p=preview(a,List.of(line(c)));
        write(b,"/sale-transactions/preview",draft(List.of(line(c))),404);confirm(b,p,404);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",UUID.randomUUID(),a.farm(),b.user());
        Actor w=new Actor(b.token(),a.farm(),b.user());confirm(w,p,403);read(w,"/sale-transactions",403);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",b.farm(),b.user());
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",a.farm(),a.user());
        jdbc.update("update farm_memberships set farm_role='FARM_OWNER' where farm_id=? and user_id=?",a.farm(),b.user());
        confirm(w,p,404);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",a.farm(),b.user());
        jdbc.update("update farm_memberships set farm_role='FARM_OWNER' where farm_id=? and user_id=?",a.farm(),a.user());
        jdbc.update("update farm_memberships set farm_role='FARM_OWNER' where farm_id=? and user_id=?",b.farm(),b.user());
        var sale=confirm(a,p,201);read(b,"/sale-transactions/"+sale.path("id").asText(),404);
        jdbc.update("update farm_memberships set status='DISABLED' where farm_id=? and user_id=?",a.farm(),a.user());confirm(a,p,403);
    }
    JsonNode plan(Actor a,String... cattle) throws Exception {
        var rows=Arrays.stream(cattle).map(c->Map.of("cattleId",c,"expectedWeightKg",300,"expectedPricePerKg",80000,"preparationStatus","PLANNED")).toList();
        return write(a,"/sale-plans",Map.of("name","Sale plan","expectedSaleDate","2026-09-01","items",rows),201);
    }
    @Test void partialSalePreservesSoldItemsAndCompletesOnlyWhenAllRemainingAreSold() throws Exception {
        Actor a=owner();String c=cattle(a),d=cattle(a);var plan=plan(a,c,d);String path="/sale-plans/"+plan.path("id").asText();
        var row=line(c);row.put("salePlanItemId",plan.at("/items/0/id").asText());confirm(a,preview(a,List.of(row)),201);
        var partial=read(a,path,200);assertThat(partial.path("status").asText()).isEqualTo("PARTIALLY_SOLD");
        assertThat(partial.at("/items/0/preparationStatus").asText()).isEqualTo("SOLD");
        assertThat(partial.path("version").asLong()).isEqualTo(1);
        var replacement=Map.of("expectedVersion",1,"items",List.of(Map.of("cattleId",d,"expectedWeightKg",310,"expectedPricePerKg",90000,"preparationStatus","READY")));
        var edited=call(as(put(path+"/items"),a).header("Idempotency-Key",UUID.randomUUID()),replacement,200);
        assertThat(edited.path("items").size()).isEqualTo(2);
        assertThat(edited.path("items").findValuesAsText("preparationStatus")).contains("SOLD","READY");
        confirm(a,preview(a,List.of(line(d))),201);
        var complete=read(a,path,200);assertThat(complete.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(complete.at("/estimate/totalExpectedRevenue").isNull()).isTrue();
        assertThat(complete.at("/estimate/reasons").findValuesAsText("code")).contains("PLAN_COMPLETED");
    }
    @Test void changingLinkedPlanAfterPreviewRequiresFreshConfirmation() throws Exception {
        Actor a=owner();String c=cattle(a);var plan=plan(a,c);var row=line(c);row.put("salePlanItemId",plan.at("/items/0/id").asText());
        var p=preview(a,List.of(row));
        call(as(put("/sale-plans/"+plan.path("id").asText()),a).header("Idempotency-Key",UUID.randomUUID()),
                Map.of("expectedVersion",0,"name","Updated","expectedSaleDate","2026-09-01"),200);
        confirm(a,p,409);assertThat(state(c)).isEqualTo("ACTIVE");
        confirm(a,preview(a,List.of(row)),201);
    }
    @Test void lateAuditFailureRollsBackSaleStatusMembershipPlanAndReceipt() throws Exception {
        Actor a=owner();String c=cattle(a);var plan=plan(a,c);var p=preview(a,List.of(line(c)));
        String constraint="reject_sale_"+UUID.randomUUID().toString().replace("-","");
        jdbc.execute("alter table operations_audit_logs add constraint "+constraint+" check (farm_id<>'"+a.farm()+"'::uuid or source_type<>'SALE') not valid");
        try {confirm(a,p,409);} finally {jdbc.execute("alter table operations_audit_logs drop constraint "+constraint);}
        assertThat(state(c)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where cattle_id=? and effective_to is null",Integer.class,UUID.fromString(c))).isEqualTo(1);
        assertThat(read(a,"/sale-plans/"+plan.path("id").asText(),200)).isEqualTo(plan);
        assertThat(jdbc.queryForObject("select count(*) from sale_transactions where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_sale_items where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/sale-transactions/confirm'",Integer.class,a.farm())).isZero();
        confirm(a,p,201);
    }
    @Test void concurrentDifferentPreviewsHaveExactlyOneSuccessfulSale() throws Exception {
        Actor a=owner();String c=cattle(a);var one=preview(a,List.of(line(c)));var two=preview(a,List.of(line(c)));
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var futures=new ArrayList<Future<Integer>>();
            for(var p:List.of(one,two))futures.add(pool.submit(()->{
                gate.await();return mvc.perform(as(post("/sale-transactions/confirm"),a).header("Idempotency-Key",UUID.randomUUID()).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("previewId",p.path("id").asText())))).andReturn().getResponse().getStatus();
            }));
            gate.countDown();assertThat(List.of(futures.get(0).get(15,TimeUnit.SECONDS),futures.get(1).get(15,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201,409);
        }
        assertThat(jdbc.queryForObject("select count(*) from cattle_sale_items where cattle_id=?",Integer.class,UUID.fromString(c))).isEqualTo(1);
    }
    @Test void currentMembershipAndAllIndividualEventKindsProtectBackdatedSales() throws Exception {
        Actor a=owner();
        List<String> inserts=List.of(
                "insert into care_records(id,farm_id,cattle_id,performed_at,content,result,created_by) values (?,?,?,'2026-09-02','Care','Done',?)",
                "insert into vaccination_records(id,farm_id,cattle_id,vaccinated_at,vaccine_name,dosage,created_by) values (?,?,?,'2026-09-02','Vaccine','1ml',?)",
                "insert into treatment_records(id,farm_id,cattle_id,started_at,ended_at,condition_description,dosage,created_by) values (?,?,?,'2026-08-30','2026-09-02','Check','No medication',?)"
        );
        for(String sql:inserts) {
            String c=cattle(a);jdbc.update(sql,UUID.randomUUID(),a.farm(),UUID.fromString(c),a.user());
            write(a,"/sale-transactions/preview",draft(List.of(line(c))),409);
        }
        String changed=cattle(a);
        jdbc.update("update cattle_batch_memberships set effective_from='2026-09-02' where cattle_id=?",UUID.fromString(changed));
        write(a,"/sale-transactions/preview",draft(List.of(line(changed))),409);
    }
    @Test void plannedFutureWorkDoesNotPreventSaleAndLaterAnimalWritesAreBlocked() throws Exception {
        Actor a=owner();String c=cattle(a);
        jdbc.update("insert into care_schedules(id,farm_id,cattle_id,task_content,scheduled_at,priority,status,created_by) values (?,?,?,'Planned care','2026-09-10','NORMAL','PLANNED',?)",UUID.randomUUID(),a.farm(),UUID.fromString(c),a.user());
        var p=preview(a,List.of(line(c)));confirm(a,p,201);
        write(a,"/cattle/"+c+"/growth-records",Map.of("measuredAt","2026-09-02T10:00:00","weightKg",350),409);
        assertThatThrownBy(()->jdbc.update("insert into cattle_exit_records(id,farm_id,cattle_id,exit_type,exited_at,reason,confirmed_by) values (?,?,?,'DEATH','2026-09-03','No double terminal',?)",
                UUID.randomUUID(),a.farm(),UUID.fromString(c),a.user())).isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void snapshotsAreImmutableAndRepeatedConfirmationKeyCannotChangePreview() throws Exception {
        Actor a=owner();String c=cattle(a);var p=preview(a,List.of(line(c)));
        var body=Map.of("previewId",p.path("id").asText());
        var first=call(as(post("/sale-transactions/confirm"),a).header("Idempotency-Key","confirm-key"),body,201);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and user_id=? "
                + "and method='POST' and route='/sale-transactions/confirm' and command_key='confirm-key' and response is null",
                Integer.class,a.farm(),a.user())).isEqualTo(1);
        assertThat(call(as(post("/sale-transactions/confirm"),a).header("Idempotency-Key","confirm-key"),body,201)).isEqualTo(first);
        call(as(post("/sale-transactions/confirm"),a).header("Idempotency-Key","confirm-key"),Map.of("previewId",UUID.randomUUID()),409);
        assertThatThrownBy(()->jdbc.update("update cattle_sale_items set price_per_kg=1 where cattle_id=?",UUID.fromString(c)))
                .isInstanceOf(DataIntegrityViolationException.class);
        read(a,"/sale-transactions?size=51",400);read(a,"/sale-transactions?page=-1",400);
    }
    @Test void saleUpdatesOtherOpenPlansWithoutRevivingCancelledPlans() throws Exception {
        Actor a=owner();String c=cattle(a);var one=plan(a,c);var cancelled=plan(a,c);
        write(a,"/sale-plans/"+cancelled.path("id").asText()+"/cancel",Map.of("expectedVersion",0,"reason","Not needed"),200);
        confirm(a,preview(a,List.of(line(c))),201);
        assertThat(read(a,"/sale-plans/"+one.path("id").asText(),200).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(read(a,"/sale-plans/"+cancelled.path("id").asText(),200).path("status").asText()).isEqualTo("CANCELLED");
    }
    @Test void oppositeTerminalRecordBlocksSaleEvenIfLegacyStatusIsStillActive() throws Exception {
        Actor a=owner();String c=cattle(a);var p=preview(a,List.of(line(c)));
        jdbc.update("insert into cattle_exit_records(id,farm_id,cattle_id,exit_type,exited_at,reason,confirmed_by) values (?,?,?,'DEATH','2026-08-31','Recorded exit',?)",UUID.randomUUID(),a.farm(),UUID.fromString(c),a.user());
        confirm(a,p,409);
        assertThat(jdbc.queryForObject("select count(*) from cattle_sale_items where cattle_id=?",Integer.class,UUID.fromString(c))).isZero();
    }
}
