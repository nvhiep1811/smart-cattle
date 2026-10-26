package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.flyway.default-schema=phase2a4b_report_verify",
        "spring.jpa.properties.hibernate.default_schema=phase2a4b_report_verify",
        "spring.datasource.hikari.schema=phase2a4b_report_verify","spring.data.redis.database=15"})
@AutoConfigureMockMvc
class ScopedFinancialIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(String token,UUID farm,UUID user) {}
    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase2a4b_report_verify");
        String n="scope_"+UUID.randomUUID().toString().replace("-","");
        var d=call(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;}),Map.of("username",n,"email",n+"@example.test","password","StrongPass!123","farmName",n),201);
        return new Actor(d.path("token").asText(),UUID.fromString(d.at("/user/memberships/0/farmId").asText()),UUID.fromString(d.at("/user/id").asText()));
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Actor a) {return r.header("Authorization","Bearer "+a.token()).header("X-Farm-Id",a.farm());}
    JsonNode call(MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        if(body!=null)r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor a,String path,Object body) throws Exception {return call(as(post(path),a).header("Idempotency-Key",UUID.randomUUID()),body,201);}
    UUID cattle(Actor a) throws Exception {
        return UUID.fromString(write(a,"/cattle",Map.of("code","S"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01","source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY")).path("id").asText());
    }
    UUID batch(Actor a) {UUID id=UUID.randomUUID();jdbc.update("insert into production_batches(id,farm_id,name,start_date,status) values (?,?,?,'2026-01-01','ACTIVE')",id,a.farm(),id.toString());return id;}
    void expense(Actor a,UUID c,UUID batch,int amount,String day) {jdbc.update("insert into expense_records(id,farm_id,cattle_id,production_batch_id,category,amount,incurred_date,description,created_by,status) values (?,?,?,?,'TEST',?,?::date,'Test',?,'ACTIVE')",UUID.randomUUID(),a.farm(),c,batch,amount,day,a.user());}
    String path(String scope,UUID id) {return "/reports/"+scope+"/"+id+"/financial";}
    JsonNode report(Actor a,String scope,UUID id) throws Exception {return call(as(get(path(scope,id)+"?from=2026-09-01&to=2026-10-01"),a),null,200);}
    BigDecimal unresolved(JsonNode r) {BigDecimal total=BigDecimal.ZERO;for(var x:r.at("/farmContext/unresolvedCattleExpenses"))total=total.add(x.path("amount").decimalValue());return total;}

    @Test void historyNotCurrentBatchDeterminesCostsAndAmbiguousDatesRemainUnresolved() throws Exception {
        var a=owner();UUID c=cattle(a),first=batch(a),second=batch(a);
        jdbc.update("update cattle_batch_memberships set production_batch_id=?,effective_to='2026-09-10T12:00:00' where cattle_id=? and effective_to is null",first,c);
        jdbc.update("insert into cattle_batch_memberships(id,farm_id,cattle_id,production_batch_id,effective_from,effective_to,source) values (?,?,?,?,'2026-09-10T12:00:00','2026-09-20','REASSIGN')",UUID.randomUUID(),a.farm(),c,second);
        jdbc.update("update cattle set production_batch_id=? where id=?",second,c);
        expense(a,c,null,10,"2026-09-05");expense(a,c,null,20,"2026-09-10");expense(a,c,null,30,"2026-09-25");expense(a,null,second,40,"2026-09-15");expense(a,null,null,50,"2026-09-15");
        var one=report(a,"production-batches",first);var two=report(a,"production-batches",second);
        assertThat(one.path("identifiedExpenses").decimalValue()).isEqualByComparingTo("10");
        assertThat(two.path("directExpenses").decimalValue()).isEqualByComparingTo("40");
        assertThat(two.path("attributedCattleExpenses").decimalValue()).isEqualByComparingTo("0");
        assertThat(unresolved(one)).isEqualByComparingTo("50");assertThat(unresolved(two)).isEqualByComparingTo("50");
        assertThat(two.at("/farmContext/farmGeneralExpenses").decimalValue()).isEqualByComparingTo("50");
        var cow=report(a,"cattle",c);assertThat(cow.path("directExpenses").decimalValue()).isEqualByComparingTo("60");
        assertThat(cow.path("periodDifference").decimalValue()).isEqualByComparingTo("-60");
    }
    @Test void saleAtClosedMembershipEndUsesHistoricalBatchNotCurrentField() throws Exception {
        var a=owner();UUID c=cattle(a),old=batch(a),current=batch(a);
        jdbc.update("update cattle_batch_memberships set production_batch_id=? where cattle_id=?",old,c);
        jdbc.update("update cattle set production_batch_id=? where id=?",current,c);
        var p=write(a,"/sale-transactions/preview",Map.of("soldAt","2026-09-11T10:00:00","items",List.of(Map.of("cattleId",c,"actualWeightKg",300,"pricePerKg",10))));
        write(a,"/sale-transactions/confirm",Map.of("previewId",p.path("id").asText()));
        assertThat(report(a,"production-batches",old).path("revenue").decimalValue()).isEqualByComparingTo("3000");
        assertThat(report(a,"production-batches",current).path("revenue").decimalValue()).isEqualByComparingTo("0");
        assertThat(report(a,"cattle",c).path("revenue").decimalValue()).isEqualByComparingTo("3000");
    }
    @Test void knownNullBatchIsNotSilentlyAssignedAndEmptyBatchHasNoProfitClaim() throws Exception {
        var a=owner();UUID c=cattle(a),b=batch(a);expense(a,c,null,70,"2026-09-15");
        var r=report(a,"production-batches",b);
        assertThat(r.path("identifiedExpenses").decimalValue()).isEqualByComparingTo("0");
        assertThat(unresolved(r)).isEqualByComparingTo("70");
        assertThat(r.at("/farmContext/unresolvedCattleExpenses/0/reason").asText()).isEqualTo("NO_BATCH");
        assertThat(r.path("interpretation").asText()).isEqualTo("IDENTIFIED_PERIOD_DIFFERENCE_NOT_PROFIT");
    }
    @Test void unresolvedSalesCountEachLineOnceAcrossAllHistoryFailureKinds() throws Exception {
        var a=owner();UUID first=batch(a),second=batch(a);
        UUID ambiguous=cattle(a),missing=cattle(a),noBatch=cattle(a),noBatchTwo=cattle(a);
        jdbc.update("update cattle_batch_memberships set production_batch_id=?,effective_to='2026-09-11T10:00:00' where cattle_id=?",first,ambiguous);
        jdbc.update("insert into cattle_batch_memberships(id,farm_id,cattle_id,production_batch_id,effective_from,source) values (?,?,?,?,'2026-09-11T10:00:00','REASSIGN')",UUID.randomUUID(),a.farm(),ambiguous,second);
        var rows=new ArrayList<Map<String,Object>>();
        for(UUID c:List.of(ambiguous,missing,noBatch,noBatchTwo))rows.add(Map.of("cattleId",c,"actualWeightKg",300,"pricePerKg",10));
        var preview=write(a,"/sale-transactions/preview",Map.of("soldAt","2026-09-11T10:00:00","items",rows));
        write(a,"/sale-transactions/confirm",Map.of("previewId",preview.path("id").asText()));
        // Simulate a legacy history gap without deleting financial facts or disabling triggers.
        jdbc.update("update cattle_batch_memberships set effective_to='2026-09-10' where cattle_id=?",missing);
        var report=report(a,"production-batches",first);
        assertThat(report.path("revenue").decimalValue()).isEqualByComparingTo("0");
        assertThat(report(a,"production-batches",second).path("revenue").decimalValue()).isEqualByComparingTo("0");
        var groups=report.at("/farmContext/unresolvedSales");
        assertThat(groups.size()).isEqualTo(3);
        Map<String,JsonNode> byReason=new HashMap<>();groups.forEach(x->byReason.put(x.path("reason").asText(),x));
        assertThat(byReason.get("AMBIGUOUS_HISTORY").path("recordCount").asLong()).isEqualTo(1);
        assertThat(byReason.get("AMBIGUOUS_HISTORY").path("amount").decimalValue()).isEqualByComparingTo("3000");
        assertThat(byReason.get("NO_HISTORY").path("recordCount").asLong()).isEqualTo(1);
        assertThat(byReason.get("NO_HISTORY").path("amount").decimalValue()).isEqualByComparingTo("3000");
        assertThat(byReason.get("NO_BATCH").path("recordCount").asLong()).isEqualTo(2);
        assertThat(byReason.get("NO_BATCH").path("amount").decimalValue()).isEqualByComparingTo("6000");
        assertThat(report(a,"cattle",ambiguous).path("revenue").decimalValue()).isEqualByComparingTo("3000");
        assertThat(jdbc.queryForObject("select sum(total_amount) from sale_transactions where farm_id=?",BigDecimal.class,a.farm())).isEqualByComparingTo("12000");
    }

    @Test void costReasonsBoundariesAndContextExcludeVoidAndForeignMoney() throws Exception {
        var a=owner();var foreign=owner();UUID target=batch(a),full=cattle(a),partial=cattle(a),gap=cattle(a);
        jdbc.update("update cattle_batch_memberships set production_batch_id=?,effective_to='2026-09-11' where cattle_id=?",target,full);
        jdbc.update("update cattle_batch_memberships set production_batch_id=?,effective_to='2026-09-10T12:00:00' where cattle_id=?",target,partial);
        jdbc.update("update cattle_batch_memberships set effective_to='2026-09-09' where cattle_id=?",gap);
        expense(a,full,null,10,"2026-09-10");expense(a,partial,null,20,"2026-09-10");expense(a,gap,null,30,"2026-09-10");
        expense(a,null,target,40,"2026-09-10");expense(a,null,null,50,"2026-09-10");
        UUID barn=UUID.randomUUID();jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Context barn',10,'ACTIVE')",barn,a.farm());
        jdbc.update("insert into expense_records(id,farm_id,barn_id,category,amount,incurred_date,description,created_by,status) values (?,?,?,'TEST',60,'2026-09-10','Shared',?,'ACTIVE')",UUID.randomUUID(),a.farm(),barn,a.user());
        UUID voided=UUID.randomUUID();jdbc.update("insert into expense_records(id,farm_id,cattle_id,category,amount,incurred_date,description,created_by,status,void_reason,voided_by,voided_at) values (?,?,?,'TEST',999,'2026-09-10','Voided',?,'VOID','Incorrect',?,now())",voided,a.farm(),gap,a.user(),a.user());
        UUID other=cattle(foreign);expense(foreign,other,null,888,"2026-09-10");expense(foreign,null,null,777,"2026-09-10");
        var preview=write(foreign,"/sale-transactions/preview",Map.of("soldAt","2026-09-11T10:00:00","items",List.of(Map.of("cattleId",other,"actualWeightKg",300,"pricePerKg",10))));
        write(foreign,"/sale-transactions/confirm",Map.of("previewId",preview.path("id").asText()));
        var r=report(a,"production-batches",target);
        assertThat(r.path("identifiedExpenses").decimalValue()).isEqualByComparingTo("50");
        assertThat(r.path("periodDifference").decimalValue()).isEqualByComparingTo("-50");
        assertThat(r.at("/farmContext/barnExpenses").decimalValue()).isEqualByComparingTo("60");
        assertThat(r.at("/farmContext/farmGeneralExpenses").decimalValue()).isEqualByComparingTo("50");
        assertThat(r.at("/farmContext/unresolvedSales").size()).isZero();
        var groups=r.at("/farmContext/unresolvedCattleExpenses");assertThat(groups.size()).isEqualTo(2);
        Map<String,JsonNode> byReason=new HashMap<>();groups.forEach(x->byReason.put(x.path("reason").asText(),x));
        assertThat(byReason.get("NO_HISTORY").path("recordCount").asLong()).isEqualTo(1);
        assertThat(byReason.get("NO_HISTORY").path("amount").decimalValue()).isEqualByComparingTo("30");
        assertThat(byReason.get("PARTIAL_OR_AMBIGUOUS_HISTORY").path("recordCount").asLong()).isEqualTo(1);
        assertThat(byReason.get("PARTIAL_OR_AMBIGUOUS_HISTORY").path("amount").decimalValue()).isEqualByComparingTo("20");
        assertThat(jdbc.queryForObject("select sum(amount) from expense_records where farm_id=? and status='ACTIVE' and incurred_date>='2026-09-01' and incurred_date<'2026-10-01'",BigDecimal.class,a.farm())).isEqualByComparingTo("210");
    }

    @Test void targetsAndRangesAreValidatedWithOwnerIsolation() throws Exception {
        var a=owner();var b=owner();UUID c=cattle(a),batch=batch(a);
        for(String route:List.of(path("cattle",c),path("production-batches",batch))) {
            call(as(get(route+"?from=2026-09-01&to=2026-10-01"),b),null,404);
            call(as(get(route),a),null,400);
            call(as(get(route+"?from=2025-01-01&to=2026-01-02"),a),null,200);
            call(as(get(route+"?from=2025-01-01&to=2026-01-03"),a),null,400);
        }
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",a.farm(),a.user());
        call(as(get(path("cattle",c)+"?from=2026-09-01&to=2026-10-01"),a),null,403);
    }
}
