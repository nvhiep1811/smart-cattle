package com.smartcattle.core_service.integration.sales;

import java.time.LocalDateTime;
import java.time.LocalDate;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.dao.DataIntegrityViolationException;
import static com.smartcattle.core_service.testsupport.catalog.LotFixtures.existingLot;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.flyway.default-schema=phase2a1_sales_verify",
        "spring.jpa.properties.hibernate.default_schema=phase2a1_sales_verify",
        "spring.datasource.hikari.schema=phase2a1_sales_verify", "spring.data.redis.database=15"})
@AutoConfigureMockMvc
class SalePlanIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(String token, UUID farm, UUID user) {}

    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase2a1_sales_verify");
        String name="sales_"+UUID.randomUUID().toString().replace("-","");
        var data=call(post("/test/farms").with(r->{r.setRemoteAddr(name);return r;}),
                Map.of("username",name,"email",name+"@example.test","password","StrongPass!123","farmName",name),201);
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
    JsonNode write(Actor a,MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        return call(as(r,a).header("Idempotency-Key",UUID.randomUUID()),body,expected);
    }
    JsonNode read(Actor a,String route,int expected) throws Exception {return call(as(get(route),a),null,expected);}
    String cattle(Actor a) throws Exception {
        return write(a,post("/cattle"),Map.of("code","S"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01",
                "source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"),201).path("id").asText();
    }
    Map<String,Object> item(String cattle,String kg,String price) {
        var row=new HashMap<String,Object>();row.put("cattleId",cattle);row.put("preparationStatus","PLANNED");
        if(kg!=null)row.put("expectedWeightKg",kg);if(price!=null)row.put("expectedPricePerKg",price);return row;
    }
    Map<String,Object> plan(List<Map<String,Object>> items) {
        return new HashMap<>(Map.of("name","September sale","expectedSaleDate","2026-09-30","items",items));
    }
    JsonNode create(Actor a,List<Map<String,Object>> items) throws Exception {return write(a,post("/sale-plans"),plan(items),201);}

    String lot(Actor a) throws Exception {
        return existingLot(jdbc, a.farm(), "Lô " + UUID.randomUUID().toString().substring(0,6),
                "2026-01-01").toString();
    }
    void inLot(String cattle,String lot) {
        jdbc.update("update cattle set production_batch_id=?::uuid where id=?::uuid",lot,cattle);
        jdbc.update("update cattle_batch_memberships set production_batch_id=?::uuid where cattle_id=?::uuid and effective_to is null",lot,cattle);
    }
    UUID member(Actor a) {
        return jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?",UUID.class,a.farm(),a.user());
    }
    void sell(Actor a,String cattle) throws Exception {
        String preview=write(a,post("/sale-transactions/preview"),Map.of("soldAt",LocalDateTime.now().minusMinutes(1).withNano(0).toString(),
                "items",List.of(Map.of("cattleId",cattle,"actualWeightKg",300,"pricePerKg",85000))),201).path("id").asText();
        write(a,post("/sale-transactions/confirm"),Map.of("previewId",preview),201);
    }

    @Test void aTicketCarriesTheDealAndBelongsToOneLot() throws Exception {
        Actor a=owner();String one=lot(a),two=lot(a);
        String c1=cattle(a),c2=cattle(a),c3=cattle(a);inLot(c1,one);inLot(c2,one);inLot(c3,two);
        // One ticket, one lot.
        write(a,post("/sale-plans"),plan(List.of(item(c1,"300",null),item(c3,"300",null))),400);
        var deal=plan(List.of(item(c1,"300",null),item(c2,"310","86000")));
        String pickup=LocalDate.now().plusDays(3)+"T07:00:00";
        // The buyer's time is still ahead.
        deal.put("buyer","Anh Tư");deal.put("pricePerKg","85000");deal.put("pickupAt",LocalDateTime.now().minusHours(2).withNano(0).toString());
        write(a,post("/sale-plans"),deal,400);
        deal.put("pickupAt",pickup);
        var made=write(a,post("/sale-plans"),deal,201);
        assertThat(made.path("productionBatchId").asText()).isEqualTo(one);
        assertThat(made.path("buyer").asText()).isEqualTo("Anh Tư");
        assertThat(made.path("pricePerKg").decimalValue()).isEqualByComparingTo("85000");
        assertThat(made.path("pickupAt").asText()).isEqualTo(pickup);
        // A cow without its own price takes the deal's.
        assertThat(made.at("/items/0/expectedPricePerKg").decimalValue()).isEqualByComparingTo("85000");
        assertThat(made.at("/items/1/expectedPricePerKg").decimalValue()).isEqualByComparingTo("86000");
        // One open ticket a lot: a second is refused until the first is cancelled.
        write(a,post("/sale-plans"),plan(List.of(item(c2,"310",null))),409);
        write(a,post("/sale-plans/"+made.path("id").asText()+"/cancel"),Map.of("expectedVersion",made.path("version").asLong(),"reason","Đổi khách"),200);
        assertThat(write(a,post("/sale-plans"),plan(List.of(item(c2,"310",null))),201).path("productionBatchId").asText()).isEqualTo(one);
    }

    @Test void aTicketWithADeliveryIsClosedNotCancelled() throws Exception {
        Actor a=owner();String c1=cattle(a),c2=cattle(a);
        var made=create(a,List.of(item(c1,"300","85000"),item(c2,"300","85000")));
        String id=made.path("id").asText();
        // Nothing delivered: closing is not for it, cancelling is.
        write(a,post("/sale-plans/"+id+"/close"),Map.of("expectedVersion",made.path("version").asLong(),"reason","Xong"),409);
        sell(a,c1);
        var partly=read(a,"/sale-plans/"+id,200);
        assertThat(partly.path("status").asText()).isEqualTo("PARTIALLY_SOLD");
        write(a,post("/sale-plans/"+id+"/cancel"),Map.of("expectedVersion",partly.path("version").asLong(),"reason","Khách bỏ"),409);
        var closed=write(a,post("/sale-plans/"+id+"/close"),Map.of("expectedVersion",partly.path("version").asLong(),"reason","Khách chỉ lấy 1 con"),200);
        assertThat(closed.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(closed.path("items").findValuesAsText("cattleId")).containsExactly(c1);
    }

    @Test void theWeighTaskFollowsTheTicket() throws Exception {
        Actor a=owner();String c1=cattle(a);
        var made=create(a,List.of(item(c1,"300","85000")));
        String id=made.path("id").asText();
        LocalDateTime at=LocalDate.now().plusDays(3).atTime(7,0);
        String task=write(a,post("/sale-plans/"+id+"/weigh-task"),Map.of("membershipId",member(a),"at",at.toString()),201)
                .path("workTaskId").asText();
        // The run names its cows: they are not changed under it.
        write(a,put("/sale-plans/"+id+"/items"),Map.of("expectedVersion",made.path("version").asLong(),
                "items",List.of(item(c1,"300","85000"),item(cattle(a),"300","85000"))),409);
        // Same buyer, a day later: the task moves with it, keeping its length.
        var due0=jdbc.queryForObject("select due_at from work_tasks where id=?::uuid",LocalDateTime.class,task);
        var moved=new HashMap<String,Object>(Map.of("expectedVersion",made.path("version").asLong(),"name","September sale",
                "expectedSaleDate",at.plusDays(1).toLocalDate().toString(),"pickupAt",at.plusDays(1).toString()));
        var after=write(a,put("/sale-plans/"+id),moved,200);
        assertThat(jdbc.queryForObject("select scheduled_at from work_tasks where id=?::uuid",LocalDateTime.class,task)).isEqualTo(at.plusDays(1));
        assertThat(jdbc.queryForObject("select due_at from work_tasks where id=?::uuid",LocalDateTime.class,task)).isEqualTo(due0.plusDays(1));
        // Cancelled: the task goes with it, saying why.
        write(a,post("/sale-plans/"+id+"/cancel"),Map.of("expectedVersion",after.path("version").asLong(),"reason","Khách bỏ"),200);
        assertThat(jdbc.queryForObject("select status from work_tasks where id=?::uuid",String.class,task)).isEqualTo("CANCELLED");
    }

    @Test void aWeighTaskWithoutATimeStartsWhenTheBuyerComes() throws Exception {
        Actor a=owner();String c1=cattle(a),c2=cattle(a);
        // No pickup time on the ticket and none asked: say when.
        String bare=create(a,List.of(item(c1,"300","85000"))).path("id").asText();
        write(a,post("/sale-plans/"+bare+"/weigh-task"),Map.of("membershipId",member(a)),400);
        LocalDateTime pickup=LocalDate.now().plusDays(2).atTime(6,30);
        var deal=plan(List.of(item(c2,"300","85000")));deal.put("pickupAt",pickup.toString());
        String id=write(a,post("/sale-plans"),deal,201).path("id").asText();
        var task=write(a,post("/sale-plans/"+id+"/weigh-task"),Map.of("membershipId",member(a)),201);
        assertThat(LocalDateTime.parse(task.path("scheduledAt").asText())).isEqualTo(pickup);
    }

    @Test void aWeighingUnderWayKeepsItsTime() throws Exception {
        Actor a=owner();String c1=cattle(a);
        var made=create(a,List.of(item(c1,"300","85000")));
        String id=made.path("id").asText();
        LocalDateTime at=LocalDateTime.now().withNano(0).withSecond(0);
        String task=write(a,post("/sale-plans/"+id+"/weigh-task"),Map.of("membershipId",member(a),"at",at.toString()),201)
                .path("workTaskId").asText();
        long v=jdbc.queryForObject("select version from work_tasks where id=?::uuid",Long.class,task);
        write(a,post("/work-tasks/"+task+"/start"),Map.of("expectedVersion",v),200);
        var moved=new HashMap<String,Object>(Map.of("expectedVersion",made.path("version").asLong(),"name","September sale",
                "expectedSaleDate",at.plusDays(1).toLocalDate().toString(),"pickupAt",at.plusDays(1).toString()));
        write(a,put("/sale-plans/"+id),moved,409);
    }

    @Test void createComputesRoundedLineTotalsWithoutChangingCattleOrExpenses() throws Exception {
        Actor a=owner();String c=cattle(a),d=cattle(a);
        var result=create(a,List.of(item(c,"300.125","85000.50"),item(d,"250","80000")));
        assertThat(result.path("status").asText()).isEqualTo("PLANNED");
        assertThat(result.path("version").asLong()).isZero();
        assertThat(result.at("/estimate/totalExpectedWeightKg").decimalValue()).isEqualByComparingTo("550.125");
        assertThat(result.at("/estimate/totalExpectedRevenue").decimalValue()).isEqualByComparingTo("45510775.06");
        assertThat(result.at("/items/0/expectedAmount").decimalValue()).isEqualByComparingTo("25510775.06");
        assertThat(result.at("/estimate/reasons").isEmpty()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=? and status='ACTIVE'",Integer.class,a.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select sum(amount) from expense_records where farm_id=?",BigDecimal.class,a.farm())).isEqualByComparingTo("2000");
        assertThat(read(a,"/sale-plans/"+result.path("id").asText(),200)).isEqualTo(result);
    }
    @Test void incompleteOrEmptyPlanNeverReportsZeroRevenue() throws Exception {
        Actor a=owner();
        var empty=create(a,List.of());
        assertThat(empty.at("/estimate/totalExpectedRevenue").isNull()).isTrue();
        assertThat(empty.at("/estimate/reasons").findValuesAsText("code")).contains("NO_ITEMS");
        var result=create(a,List.of(item(cattle(a),"300",null),item(cattle(a),null,"100")));
        assertThat(result.at("/estimate/totalExpectedRevenue").isNull()).isTrue();
        assertThat(result.at("/estimate/totalExpectedWeightKg").isNull()).isTrue();
        assertThat(result.at("/estimate/reasons").findValuesAsText("code")).contains("MISSING_PRICE","MISSING_WEIGHT");
    }
    @Test void zeroPriceIsExplicitAndRoundingIsPerLine() throws Exception {
        Actor a=owner();
        var result=create(a,List.of(item(cattle(a),"0.125","1"),item(cattle(a),"0.125","1"),item(cattle(a),"100","0")));
        assertThat(result.at("/estimate/totalExpectedRevenue").decimalValue()).isEqualByComparingTo("0.26");
    }
    @Test void ownerOnlyAndTenantIsolationApplyToEveryEndpoint() throws Exception {
        Actor a=owner(),b=owner();String id=create(a,List.of()).path("id").asText();
        read(b,"/sale-plans/"+id,404);
        assertThat(read(b,"/sale-plans",200).path("items").isEmpty()).isTrue();
        write(b,put("/sale-plans/"+id),Map.of("expectedVersion",0,"name","Foreign","expectedSaleDate","2026-10-01"),404);
        write(b,put("/sale-plans/"+id+"/items"),Map.of("expectedVersion",0,"items",List.of()),404);
        write(b,post("/sale-plans/"+id+"/cancel"),Map.of("expectedVersion",0,"reason","No"),404);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",UUID.randomUUID(),a.farm(),b.user());
        Actor worker=new Actor(b.token(),a.farm(),b.user());
        read(worker,"/sale-plans",403);read(worker,"/sale-plans/"+id,403);
        write(worker,post("/sale-plans"),plan(List.of()),403);
        write(worker,put("/sale-plans/"+id),Map.of("expectedVersion",0,"name","Denied","expectedSaleDate","2026-10-01"),403);
        write(worker,put("/sale-plans/"+id+"/items"),Map.of("expectedVersion",0,"items",List.of()),403);
        write(worker,post("/sale-plans/"+id+"/cancel"),Map.of("expectedVersion",0,"reason","No"),403);
        jdbc.update("update users set platform_role='SUPER_ADMIN' where id=?",b.user());
        Actor admin=new Actor(b.token(),a.farm(),b.user());read(admin,"/sale-plans/"+id,403);
        call(get("/sale-plans"),null,401);
    }
    @Test void selectionRejectsDuplicateForeignTerminalAndDeletedCattleAtomically() throws Exception {
        Actor a=owner(),b=owner();String c=cattle(a),foreign=cattle(b);
        write(a,post("/sale-plans"),plan(List.of(item(c,"100","10"),item(c,"100","10"))),400);
        write(a,post("/sale-plans"),plan(List.of(item(c,"100","10"),item(foreign,"100","10"))),404);
        for(String state:List.of("SOLD","EXITED")) {
            jdbc.update("update cattle set status=? where id=?",state,UUID.fromString(c));
            write(a,post("/sale-plans"),plan(List.of(item(c,"100","10"))),409);
        }
        jdbc.update("update cattle set status='ACTIVE',deleted_at=now() where id=?",UUID.fromString(c));
        write(a,post("/sale-plans"),plan(List.of(item(c,"100","10"))),404);
        assertThat(read(a,"/sale-plans",200).path("items").isEmpty()).isTrue();
    }
    @Test void replacementKeepsIdsPreventsLostUpdatesAndAllowsRemovingIneligibleCattle() throws Exception {
        Actor a=owner();String c=cattle(a),d=cattle(a);
        var first=create(a,List.of(item(c,"100","10"),item(d,"100","10")));String id=first.path("id").asText();
        String itemId=first.at("/items/0/id").asText();
        jdbc.update("update cattle set status='SOLD' where id=?",UUID.fromString(d));
        var stale=read(a,"/sale-plans/"+id,200);
        assertThat(stale.at("/estimate/totalExpectedRevenue").isNull()).isTrue();
        assertThat(stale.at("/estimate/reasons").findValuesAsText("code")).contains("CATTLE_INELIGIBLE");
        var changed=write(a,put("/sale-plans/"+id+"/items"),Map.of("expectedVersion",0,"items",List.of(item(c,"110","10"))),200);
        assertThat(changed.at("/items/0/id").asText()).isEqualTo(itemId);
        assertThat(changed.path("version").asLong()).isEqualTo(1);
        assertThat(changed.at("/estimate/totalExpectedRevenue").decimalValue()).isEqualByComparingTo("1100");
        write(a,put("/sale-plans/"+id+"/items"),Map.of("expectedVersion",0,"items",List.of()),409);
        assertThat(jdbc.queryForObject("select count(*) from sale_plan_items where sale_plan_id=?",Integer.class,UUID.fromString(id))).isEqualTo(2);
    }
    @Test void metadataVersionCancellationAndReplayAreConsistent() throws Exception {
        Actor a=owner();var body=plan(List.of(item(cattle(a),"100","2")));
        var first=call(as(post("/sale-plans"),a).header("Idempotency-Key","create"),body,201);String id=first.path("id").asText();
        assertThat(call(as(post("/sale-plans"),a).header("Idempotency-Key","create"),body,201)).isEqualTo(first);
        var changedBody=new HashMap<>(body);changedBody.put("name","Different");
        call(as(post("/sale-plans"),a).header("Idempotency-Key","create"),changedBody,409);
        var updated=write(a,put("/sale-plans/"+id),Map.of("expectedVersion",0,"name","October","expectedSaleDate","2026-10-01"),200);
        assertThat(updated.path("name").asText()).isEqualTo("October");
        var cancel=Map.of("expectedVersion",1,"reason","Postponed");
        var cancelled=call(as(post("/sale-plans/"+id+"/cancel"),a).header("Idempotency-Key","cancel"),cancel,200);
        assertThat(cancelled.path("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.at("/estimate/totalExpectedRevenue").isNull()).isTrue();
        assertThat(call(as(post("/sale-plans/"+id+"/cancel"),a).header("Idempotency-Key","cancel"),cancel,200)).isEqualTo(cancelled);
        write(a,put("/sale-plans/"+id+"/items"),Map.of("expectedVersion",2,"items",List.of()),409);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='SALE_PLAN'",Integer.class,a.farm())).isEqualTo(3);
        jdbc.update("update farm_memberships set status='DISABLED' where farm_id=? and user_id=?",a.farm(),a.user());
        call(as(post("/sale-plans"),a).header("Idempotency-Key","create"),body,403);
    }
    @Test void validationRejectsOverprecisionUnknownFieldsAndUnboundedInputs() throws Exception {
        Actor a=owner();String c=cattle(a);
        for(var row:List.of(item(c,"0","1"),item(c,"1","-1"),item(c,"1.0001","1"),item(c,"1","0.001")))
            write(a,post("/sale-plans"),plan(List.of(row)),400);
        var forged=plan(List.of());forged.put("totalExpectedRevenue",100);write(a,post("/sale-plans"),forged,400);
        var row=item(c,"1","1");row.put("farmId",UUID.randomUUID());write(a,post("/sale-plans"),plan(List.of(row)),400);
        write(a,post("/sale-plans"),plan(Collections.nCopies(201,item(c,"1","1"))),400);
        call(as(post("/sale-plans"),a),plan(List.of()),400);
        read(a,"/sale-plans?size=51",400);read(a,"/sale-plans?page=-1",400);
    }
    @Test void concurrentEditsOfSameVersionProduceOneWinner() throws Exception {
        Actor a=owner();String id=create(a,List.of()).path("id").asText();
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var results=new ArrayList<Future<Integer>>();
            for(String name:List.of("First editor","Second editor")) {
                results.add(pool.submit(()->{
                    start.await();
                    return mvc.perform(as(put("/sale-plans/"+id),a).header("Idempotency-Key",UUID.randomUUID())
                            .contentType("application/json").content(json.writeValueAsString(Map.of(
                                     "expectedVersion",0,"name",name,"expectedSaleDate","2026-10-01"))))
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            assertThat(List.of(results.get(0).get(15,TimeUnit.SECONDS),
                    results.get(1).get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        }
        assertThat(read(a,"/sale-plans/"+id,200).path("version").asLong()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where source_type='SALE_PLAN' and source_id=?",Integer.class,UUID.fromString(id))).isEqualTo(2);
    }
    @Test void compositeForeignKeysAndUniqueItemsHoldEvenForDirectSql() throws Exception {
        Actor a=owner(),b=owner();String c=cattle(a),foreign=cattle(b);
        var p=create(a,List.of(item(c,"1","1")));UUID id=UUID.fromString(p.path("id").asText());
        String sql="insert into sale_plan_items(id,farm_id,sale_plan_id,cattle_id,position,preparation_status) values (?,?,?,?,0,'PLANNED')";
        assertThatThrownBy(()->jdbc.update(sql,UUID.randomUUID(),a.farm(),id,UUID.fromString(foreign)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update(sql,UUID.randomUUID(),b.farm(),id,UUID.fromString(foreign)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update(sql,UUID.randomUUID(),a.farm(),id,UUID.fromString(c)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("update sale_plan_items set expected_price_per_kg=1.001 where sale_plan_id=?",id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void removedItemCanBeReaddedWithoutNewIdentityAndPlansDoNotReserveCattle() throws Exception {
        Actor a=owner();String c=cattle(a);var row=item(c,"200","50");
        var first=create(a,List.of(row));String id=first.path("id").asText(),itemId=first.at("/items/0/id").asText();
        create(a,List.of(row));
        write(a,put("/sale-plans/"+id+"/items"),Map.of("expectedVersion",0,"items",List.of()),200);
        row.put("preparationStatus","READY");
        var restored=write(a,put("/sale-plans/"+id+"/items"),Map.of("expectedVersion",1,"items",List.of(row)),200);
        assertThat(restored.at("/items/0/id").asText()).isEqualTo(itemId);
        assertThat(restored.at("/items/0/preparationStatus").asText()).isEqualTo("READY");
        assertThat(read(a,"/sale-plans?size=1",200).at("/page/totalElements").asLong()).isEqualTo(2);
        assertThat(read(a,"/sale-plans?page=1&size=1",200).path("items").size()).isEqualTo(1);
        jdbc.update("update cattle set deleted_at=now() where id=?",UUID.fromString(c));
        var afterDelete=read(a,"/sale-plans/"+id,200);
        assertThat(afterDelete.at("/items/0/eligible").asBoolean()).isFalse();
        assertThat(afterDelete.at("/estimate/totalExpectedRevenue").isNull()).isTrue();
    }
    @Test void invalidReplacementLeavesPreviousSelectionAndVersionIntact() throws Exception {
        Actor a=owner(),b=owner();String c=cattle(a),foreign=cattle(b);
        var original=create(a,List.of(item(c,"200","50")));String id=original.path("id").asText();
        write(a,put("/sale-plans/"+id+"/items"),Map.of("expectedVersion",0,"items",List.of(item(foreign,"1","1"))),404);
        assertThat(read(a,"/sale-plans/"+id,200)).isEqualTo(original);
        write(a,put("/sale-plans/"+id),Map.of("expectedVersion",0,"name","   ","expectedSaleDate","2026-10-01"),400);
        assertThat(read(a,"/sale-plans/"+id,200)).isEqualTo(original);
    }
    @Test void failedAuditRollsBackPlanItemsAndReceipt() throws Exception {
        Actor a=owner();String c=cattle(a);String constraint="reject_sales_"+UUID.randomUUID().toString().replace("-","");
        jdbc.execute("alter table operations_audit_logs add constraint "+constraint+" check (farm_id <> '"+a.farm()+"'::uuid) not valid");
        try {write(a,post("/sale-plans"),plan(List.of(item(c,"100","10"))),409);}
        finally {jdbc.execute("alter table operations_audit_logs drop constraint "+constraint);}
        assertThat(jdbc.queryForObject("select count(*) from sale_plans where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sale_plan_items where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/sale-plans'",Integer.class,a.farm())).isZero();
    }
}
