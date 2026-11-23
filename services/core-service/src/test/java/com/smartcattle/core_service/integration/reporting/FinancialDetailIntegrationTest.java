package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.flyway.default-schema=phase2a4c_report_verify",
        "spring.jpa.properties.hibernate.default_schema=phase2a4c_report_verify",
        "spring.datasource.hikari.schema=phase2a4c_report_verify","spring.data.redis.database=15"})
@AutoConfigureMockMvc
class FinancialDetailIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoSpyBean JdbcTemplate jdbc;
    record Actor(String token,UUID farm,UUID user) {}
    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase2a4c_report_verify");
        String n="detail_"+UUID.randomUUID().toString().replace("-","");
        var d=call(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;}),Map.of("username",n,"email",n+"@example.test","password","StrongPass!123","farmName",n),201);
        return new Actor(d.path("token").asText(),UUID.fromString(d.at("/user/memberships/0/farmId").asText()),UUID.fromString(d.at("/user/id").asText()));
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Actor a) {return r.header("Authorization","Bearer "+a.token()).header("X-Farm-Id",a.farm());}
    JsonNode call(MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        if(body!=null)r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor a,String path,Object body) throws Exception {return call(as(post(path),a).header("Idempotency-Key",UUID.randomUUID()),body,201);}
    JsonNode report(Actor a,String type,String extra) throws Exception {return call(as(get("/reports/"+type+"?from=2026-09-01&to=2026-09-12"+extra),a),null,200);}
    UUID expense(Actor a,int amount,String date) {
        UUID id=UUID.randomUUID();
        jdbc.update("insert into expense_records(id,farm_id,category,amount,incurred_date,description,created_by,status) values (?,?,'TEST',?,?::date,'Test',?,'ACTIVE')",id,a.farm(),amount,date,a.user());
        return id;
    }
    String cattle(Actor a) throws Exception {
        return write(a,"/cattle",Map.of("code","D"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01","source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY")).path("id").asText();
    }
    JsonNode preview(Actor a,String date,String... cattle) throws Exception {
        var items=Arrays.stream(cattle).map(c->Map.of("cattleId",c,"actualWeightKg",300,"pricePerKg",10)).toList();
        return write(a,"/sale-transactions/preview",Map.of("soldAt",date,"buyerInfo","Buyer","documentCode","DOC-TEST","items",items));
    }
    JsonNode sell(Actor a,String date,String... cattle) throws Exception {
        var p=preview(a,date,cattle);return write(a,"/sale-transactions/confirm",Map.of("previewId",p.path("id").asText()));
    }

    @Test void expensesReconcileAcrossPagesAndExcludeVoidForeignAndEndDate() throws Exception {
        var a=owner();var b=owner();
        UUID first=expense(a,10,"2026-09-01"),second=expense(a,20,"2026-09-01");
        expense(a,900,"2026-09-12");expense(a,800,"2026-08-31");expense(b,700,"2026-09-01");
        UUID voided=expense(a,600,"2026-09-01");
        jdbc.update("update expense_records set status='VOID',void_reason='Incorrect',voided_by=?,voided_at=now() where id=?",a.user(),voided);
        var p0=report(a,"expenses","&size=1");
        var p1=report(a,"expenses","&size=1&page=1");
        assertThat(p0.path("totalAmount").decimalValue()).isEqualByComparingTo("30");
        assertThat(p1.path("totalAmount").decimalValue()).isEqualByComparingTo("30");
        assertThat(p0.at("/rows/page/totalElements").asLong()).isEqualTo(2);
        assertThat(p0.at("/rows/page/totalPages").asLong()).isEqualTo(2);
        var ids=List.of(p0.at("/rows/items/0/id").asText(),p1.at("/rows/items/0/id").asText());
        assertThat(ids).containsExactlyElementsOf(List.of(first.toString(),second.toString()).stream().sorted(Comparator.reverseOrder()).toList());
        assertThat(report(a,"expenses","&size=1").at("/rows/items/0/id").asText()).isEqualTo(ids.getFirst());
        var emptyPage=report(a,"expenses","&page=100");
        assertThat(emptyPage.at("/rows/items").size()).isZero();
        assertThat(emptyPage.path("totalAmount").decimalValue()).isEqualByComparingTo("30");
        assertThat(report(a,"summary","").path("expenses").decimalValue()).isEqualByComparingTo("30");
    }
    @Test void expenseRowsRetainSourceAndScopeForDrillDown() throws Exception {
        var a=owner();String c=cattle(a);
        var r=call(as(get("/reports/expenses?from=2026-01-01&to=2026-01-02"),a),null,200);
        var row=r.at("/rows/items/0");
        assertThat(row.path("cattleId").asText()).isEqualTo(c);
        assertThat(row.path("sourceType").asText()).isEqualTo("INTAKE");
        assertThat(row.path("sourceId").asText()).isNotBlank();
        assertThat(row.path("amount").decimalValue()).isEqualByComparingTo("1000");
        assertThat(call(as(get("/expense-records/"+row.path("id").asText()),a),null,200).path("id").asText()).isEqualTo(row.path("id").asText());
    }
    @Test void salesCountTransactionsNotItemsAndReconcileWholePeriod() throws Exception {
        var a=owner();var b=owner();
        var sale=sell(a,"2026-09-01T00:00:00",cattle(a),cattle(a));
        sell(a,"2026-09-11T23:59:59",cattle(a));
        sell(a,"2026-08-31T23:59:59",cattle(a));
        sell(a,"2026-09-12T00:00:00",cattle(a));
        sell(b,"2026-09-01T00:00:00",cattle(b));
        preview(a,"2026-09-01T00:00:00",cattle(a));
        var r=report(a,"sales","&size=1&page=1");
        assertThat(r.path("totalAmount").decimalValue()).isEqualByComparingTo("9000");
        assertThat(r.path("cattleSoldCount").asLong()).isEqualTo(3);
        assertThat(r.path("totalSoldWeightKg").decimalValue()).isEqualByComparingTo("900");
        assertThat(r.at("/rows/page/totalElements").asLong()).isEqualTo(2);
        assertThat(r.at("/rows/items/0/id").asText()).isEqualTo(sale.path("id").asText());
        assertThat(r.at("/rows/items/0/cattleCount").asInt()).isEqualTo(2);
        assertThat(r.at("/rows/items/0/totalAmount").decimalValue()).isEqualByComparingTo("6000");
        assertThat(r.at("/rows/items/0/documentCode").asText()).isEqualTo("DOC-TEST");
        assertThat(report(a,"summary","").path("revenue").decimalValue()).isEqualByComparingTo("9000");
        assertThat(report(a,"sales","&page=100").path("totalAmount").decimalValue()).isEqualByComparingTo("9000");
    }
    @Test void emptyPeriodsValidationAndCurrentOwnerPermission() throws Exception {
        var a=owner();var b=owner();
        for(String type:List.of("expenses","sales")) {
            var r=report(a,type,"");
            assertThat(r.path("totalAmount").decimalValue()).isEqualByComparingTo("0");
            assertThat(r.at("/rows/items").size()).isZero();
            for(String extra:List.of("&page=-1","&size=0","&size=51"))call(as(get("/reports/"+type+"?from=2026-09-01&to=2026-09-12"+extra),a),null,400);
            for(String q:List.of("","?from=2026-09-01","?from=bad&to=2026-09-12","?from=2026-09-12&to=2026-09-01","?from=2026-09-01&to=2026-09-01","?from=2025-01-01&to=2026-01-03"))
                call(as(get("/reports/"+type+q),a),null,400);
            call(as(get("/reports/"+type+"?from=2025-01-01&to=2026-01-02"),a),null,200);
            call(get("/reports/"+type+"?from=2026-09-01&to=2026-09-12").header("Authorization","Bearer "+b.token()).header("X-Farm-Id",a.farm()),null,403);
        }
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",a.farm(),a.user());
        for(String type:List.of("expenses","sales"))call(as(get("/reports/"+type+"?from=2026-09-01&to=2026-09-12"),a),null,403);
    }

    // The spy only schedules a real independent writer after a real aggregate query.
    // It never substitutes a result; READ_COMMITTED would expose the changed rows below.
    @SuppressWarnings("unchecked")
    void afterTotals(String source,Callable<?> writer) {
        var armed=new AtomicBoolean(true);
        doAnswer(invocation->{
            Object result=invocation.callRealMethod();
            String sql=invocation.getArgument(0);
            if(sql.contains("count(*) count")&&sql.contains(source)&&armed.compareAndSet(true,false)) {
                try(var pool=Executors.newSingleThreadExecutor()) {pool.submit(writer).get(10,TimeUnit.SECONDS);}
            }
            return result;
        }).when(jdbc).queryForObject(anyString(),any(RowMapper.class),any(Object[].class));
    }
    @Test void expenseSnapshotSurvivesVoidCommittedBetweenTotalsAndRows() throws Exception {
        var a=owner();UUID id=expense(a,50,"2026-09-01");
        afterTotals("expense_records",()->jdbc.update("update expense_records set status='VOID',void_reason='Incorrect',voided_by=?,voided_at=now() where id=?",a.user(),id));
        try {
            var r=report(a,"expenses","");
            assertThat(r.path("totalAmount").decimalValue()).isEqualByComparingTo("50");
            assertThat(r.at("/rows/items").size()).isEqualTo(1);
            assertThat(r.at("/rows/items/0/id").asText()).isEqualTo(id.toString());
            assertThat(report(a,"expenses","").path("totalAmount").decimalValue()).isEqualByComparingTo("0");
        } finally {reset(jdbc);}
    }
    @Test void saleSnapshotExcludesConfirmationCommittedBetweenTotalsAndRows() throws Exception {
        var a=owner();String c=cattle(a);
        afterTotals("sale_transactions",()->sell(a,"2026-09-01T00:00:00",c));
        try {
            var r=report(a,"sales","");
            assertThat(r.path("totalAmount").decimalValue()).isEqualByComparingTo("0");
            assertThat(r.at("/rows/items").size()).isZero();
            assertThat(report(a,"sales","").path("totalAmount").decimalValue()).isEqualByComparingTo("3000");
        } finally {reset(jdbc);}
    }
    @Test void suspendedFarmAndDisabledMembershipRejectPreviouslyIssuedToken() throws Exception {
        var a=owner();
        for(String type:List.of("expenses","sales")) {
            String path="/reports/"+type+"?from=2026-09-01&to=2026-09-12";
            call(get(path).header("Authorization","Bearer "+a.token()),null,400);
            jdbc.update("update farm_memberships set status='DISABLED' where farm_id=? and user_id=?",a.farm(),a.user());
            call(as(get(path),a),null,403);
            jdbc.update("update farm_memberships set status='ACTIVE' where farm_id=? and user_id=?",a.farm(),a.user());
            jdbc.update("update farms set status='SUSPENDED' where id=?",a.farm());
            call(as(get(path),a),null,403);
            jdbc.update("update farms set status='ACTIVE' where id=?",a.farm());
        }
    }
}
