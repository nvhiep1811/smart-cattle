package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.flyway.default-schema=phase2a4a_report_verify",
        "spring.jpa.properties.hibernate.default_schema=phase2a4a_report_verify",
        "spring.datasource.hikari.schema=phase2a4a_report_verify","spring.data.redis.database=15"})
@AutoConfigureMockMvc
class FinancialSummaryIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(String token,UUID farm,UUID user) {}
    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase2a4a_report_verify");
        String n="report_"+UUID.randomUUID().toString().replace("-","");
        var d=call(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;}),Map.of("username",n,"email",n+"@example.test","password","StrongPass!123","farmName",n),201);
        return new Actor(d.path("token").asText(),UUID.fromString(d.at("/user/memberships/0/farmId").asText()),UUID.fromString(d.at("/user/id").asText()));
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Actor a) {return r.header("Authorization","Bearer "+a.token()).header("X-Farm-Id",a.farm());}
    JsonNode call(MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        if(body!=null)r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor a,String path,Object body) throws Exception {return call(as(post(path),a).header("Idempotency-Key",UUID.randomUUID()),body,201);}
    JsonNode summary(Actor a) throws Exception {return call(as(get("/reports/summary?from=2026-09-01&to=2026-10-01"),a),null,200);}
    UUID expense(Actor a,UUID cattle,UUID barn,UUID batch,int amount,String date) {
        UUID id=UUID.randomUUID();jdbc.update("insert into expense_records(id,farm_id,cattle_id,barn_id,production_batch_id,category,amount,incurred_date,description,created_by,status) values (?,?,?,?,?,'TEST',?,?::date,'Test',?,'ACTIVE')",id,a.farm(),cattle,barn,batch,amount,date,a.user());return id;
    }

    @Test void totalsUseIndependentSourcesAndPreserveExpenseScopes() throws Exception {
        var a=owner();UUID c=UUID.fromString(write(a,"/cattle",Map.of("code","R"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01","source","Purchased","entryDate","2026-01-01","purchasePrice",9999,"initialWeightKg",200,"initialHealthStatus","HEALTHY")).path("id").asText());
        UUID barn=UUID.randomUUID(),batch=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Barn',10,'ACTIVE')",barn,a.farm());
        jdbc.update("insert into production_batches(id,farm_id,name,start_date,status) values (?,?,'Batch','2026-01-01','ACTIVE')",batch,a.farm());
        expense(a,c,null,null,100,"2026-09-01");expense(a,null,null,batch,40,"2026-09-15");expense(a,null,barn,null,30,"2026-09-30");expense(a,null,null,null,20,"2026-09-20");
        UUID voided=expense(a,null,null,null,800,"2026-09-20");jdbc.update("update expense_records set status='VOID',void_reason='Incorrect',voided_by=?,voided_at=now() where id=?",a.user(),voided);
        expense(a,null,null,null,900,"2026-10-01");
        var p=write(a,"/sale-transactions/preview",Map.of("soldAt","2026-09-01T00:00:00","items",List.of(Map.of("cattleId",c,"actualWeightKg",300,"pricePerKg",10))));
        assertThat(summary(a).path("revenue").decimalValue()).isEqualByComparingTo("0");
        write(a,"/sale-transactions/confirm",Map.of("previewId",p.path("id").asText()));
        var r=summary(a);
        assertThat(r.path("revenue").decimalValue()).isEqualByComparingTo("3000");
        assertThat(r.path("expenses").decimalValue()).isEqualByComparingTo("190");
        assertThat(r.path("periodDifference").decimalValue()).isEqualByComparingTo("2810");
        assertThat(r.path("transactionCount").asLong()).isEqualTo(1);
        assertThat(r.path("cattleSoldCount").asLong()).isEqualTo(1);
        assertThat(r.path("totalSoldWeightKg").decimalValue()).isEqualByComparingTo("300");
        assertThat(r.at("/expenseBreakdown/cattle").decimalValue()).isEqualByComparingTo("100");
        assertThat(r.at("/expenseBreakdown/productionBatch").decimalValue()).isEqualByComparingTo("40");
        assertThat(r.at("/expenseBreakdown/barn").decimalValue()).isEqualByComparingTo("30");
        assertThat(r.at("/expenseBreakdown/farmGeneral").decimalValue()).isEqualByComparingTo("20");
        assertThat(call(as(get("/reports/summary?from=2026-08-01&to=2026-09-01"),a),null,200).path("revenue").decimalValue()).isEqualByComparingTo("0");
    }
    @Test void emptyFarmHasZeroTotalsAndCannotReadOtherFarm() throws Exception {
        var a=owner();var b=owner();expense(a,null,null,null,100,"2026-09-10");
        assertThat(summary(b).path("expenses").decimalValue()).isEqualByComparingTo("0");
        assertThat(summary(a).path("periodDifference").decimalValue()).isEqualByComparingTo("-100");
        call(get("/reports/summary?from=2026-09-01&to=2026-10-01").header("Authorization","Bearer "+b.token()).header("X-Farm-Id",a.farm()),null,403);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",a.farm(),a.user());
        call(as(get("/reports/summary?from=2026-09-01&to=2026-10-01"),a),null,403);
    }
    @Test void invalidAndUnboundedPeriodsAreRejected() throws Exception {
        var a=owner();
        for(String q:List.of("","?from=2026-09-01","?from=bad&to=2026-10-01","?from=2026-10-01&to=2026-09-01","?from=2026-09-01&to=2026-09-01","?from=2024-01-01&to=2026-01-01"))
            call(as(get("/reports/summary"+q),a),null,400);
    }
}
