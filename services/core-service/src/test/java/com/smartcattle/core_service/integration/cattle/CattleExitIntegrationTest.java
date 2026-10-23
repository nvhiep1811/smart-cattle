package com.smartcattle.core_service.integration.cattle;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.flyway.default-schema=phase2a3_exit_verify",
        "spring.jpa.properties.hibernate.default_schema=phase2a3_exit_verify",
        "spring.datasource.hikari.schema=phase2a3_exit_verify","spring.data.redis.database=15"})
@AutoConfigureMockMvc
class CattleExitIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(String token,UUID farm,UUID user) {}
    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("phase2a3_exit_verify");
        String n="exit_"+UUID.randomUUID().toString().replace("-","");
        var d=call(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;}),Map.of("username",n,"email",n+"@example.test","password","StrongPass!123","farmName",n),201);
        return new Actor(d.path("token").asText(),UUID.fromString(d.at("/user/memberships/0/farmId").asText()),UUID.fromString(d.at("/user/id").asText()));
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Actor a) {return r.header("Authorization","Bearer "+a.token()).header("X-Farm-Id",a.farm());}
    JsonNode call(MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        if(body!=null)r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor a,String path,Object body,int expected) throws Exception {return call(as(post(path),a).header("Idempotency-Key",UUID.randomUUID()),body,expected);}
    String cattle(Actor a) throws Exception {
        return write(a,"/cattle",Map.of("code","E"+UUID.randomUUID(),"breed","Brahman","sex","MALE","birthDate","2024-01-01","source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"),201).path("id").asText();
    }
    Map<String,Object> body(String c) {return new HashMap<>(Map.of("cattleId",c,"exitType","DEATH","exitedAt","2026-09-01T10:00:00","reason"," Recorded reason "));}
    String state(String c) {return jdbc.queryForObject("select status from cattle where id=?",String.class,UUID.fromString(c));}

    @Test void exitClosesHistoryWithoutSellingOrCompletingPlan() throws Exception {
        var a=owner();String c=cattle(a);
        var plan=write(a,"/sale-plans",Map.of("name","Plan","expectedSaleDate","2026-10-01","items",List.of(Map.of("cattleId",c,"preparationStatus","READY","expectedWeightKg",300,"expectedPricePerKg",1000))),201);
        var result=write(a,"/cattle-exits",body(c),201);
        assertThat(result.path("reason").asText()).isEqualTo("Recorded reason");
        assertThat(state(c)).isEqualTo("EXITED");
        assertThat(jdbc.queryForObject("select effective_to from cattle_batch_memberships where cattle_id=?",LocalDateTime.class,UUID.fromString(c))).isEqualTo(LocalDateTime.parse("2026-09-01T10:00:00"));
        assertThat(jdbc.queryForObject("select count(*) from cattle_sale_items where cattle_id=?",Integer.class,UUID.fromString(c))).isZero();
        var after=call(as(get("/sale-plans/"+plan.path("id").asText()),a),null,200);
        assertThat(after.path("status").asText()).isEqualTo("PLANNED");
        assertThat(after.at("/items/0/preparationStatus").asText()).isEqualTo("READY");
        assertThat(after.at("/items/0/eligible").asBoolean()).isFalse();
        assertThat(after.at("/estimate/totalExpectedRevenue").isNull()).isTrue();
        assertThat(call(as(get("/cattle-exits/"+result.path("id").asText()),a),null,200)).isEqualTo(result);
        assertThat(call(as(get("/cattle-exits"),a),null,200).at("/page/totalElements").asInt()).isEqualTo(1);
        write(a,"/cattle/"+c+"/growth-records",Map.of("measuredAt","2026-09-02T10:00:00","weightKg",250),409);
    }
    @Test void replayCannotDuplicateAndRevokedOwnerCannotReplay() throws Exception {
        var a=owner();String c=cattle(a);var request=body(c);
        var first=call(as(post("/cattle-exits"),a).header("Idempotency-Key","same"),request,201);
        assertThat(call(as(post("/cattle-exits"),a).header("Idempotency-Key","same"),request,201)).isEqualTo(first);
        request.put("reason","Different");call(as(post("/cattle-exits"),a).header("Idempotency-Key","same"),request,409);
        write(a,"/cattle-exits",body(c),409);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",a.farm(),a.user());
        call(as(post("/cattle-exits"),a).header("Idempotency-Key","same"),body(c),403);
        call(as(get("/cattle-exits"),a),null,403);
    }
    @Test void foreignCattleAndForeignRecordsAreHidden() throws Exception {
        var a=owner();var b=owner();String c=cattle(a);
        write(b,"/cattle-exits",body(c),404);
        var record=write(a,"/cattle-exits",body(c),201);
        call(as(get("/cattle-exits/"+record.path("id").asText()),b),null,404);
        assertThat(call(as(get("/cattle-exits"),b),null,200).at("/page/totalElements").asInt()).isZero();
    }
    @Test void invalidFieldsAndLaterActivityRejectExit() throws Exception {
        var a=owner();String c=cattle(a);var r=body(c);
        r.put("reason"," ");write(a,"/cattle-exits",r,400);
        r=body(c);r.put("exitType"," ");write(a,"/cattle-exits",r,400);
        r=body(c);r.put("status","SOLD");write(a,"/cattle-exits",r,400);
        r=body(c);r.put("exitedAt","2099-01-01T00:00:00");write(a,"/cattle-exits",r,400);
        r.put("exitedAt","2025-12-31T00:00:00");write(a,"/cattle-exits",r,400);
        call(as(post("/cattle-exits"),a),body(c),400);
        call(as(get("/cattle-exits?size=51"),a),null,400);
        jdbc.update("insert into growth_records(id,farm_id,cattle_id,measured_at,weight_kg,created_by) values (?,?,?,'2026-09-02',250,?)",UUID.randomUUID(),a.farm(),UUID.fromString(c),a.user());
        write(a,"/cattle-exits",body(c),409);assertThat(state(c)).isEqualTo("ACTIVE");
    }
    @Test void auditFailureRollsBackRecordStateHistoryAndReceipt() throws Exception {
        var a=owner();String c=cattle(a);String constraint="reject_exit_"+UUID.randomUUID().toString().replace("-","");
        jdbc.execute("alter table operations_audit_logs add constraint "+constraint+" check (farm_id<>'"+a.farm()+"'::uuid or source_type<>'CATTLE_EXIT') not valid");
        try {write(a,"/cattle-exits",body(c),409);} finally {jdbc.execute("alter table operations_audit_logs drop constraint "+constraint);}
        assertThat(state(c)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from cattle_exit_records where cattle_id=?",Integer.class,UUID.fromString(c))).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where cattle_id=? and effective_to is null",Integer.class,UUID.fromString(c))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route='/cattle-exits'",Integer.class,a.farm())).isZero();
        write(a,"/cattle-exits",body(c),201);
    }
    @Test void competingSaleAndExitHaveOneTerminalOutcome() throws Exception {
        var a=owner();String c=cattle(a);
        var p=write(a,"/sale-transactions/preview",Map.of("soldAt","2026-09-01T10:00:00","items",List.of(Map.of("cattleId",c,"actualWeightKg",300,"pricePerKg",1000))),201);
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var exit=pool.submit(()->{gate.await();return mvc.perform(as(post("/cattle-exits"),a).header("Idempotency-Key",UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(body(c)))).andReturn().getResponse().getStatus();});
            var sale=pool.submit(()->{gate.await();return mvc.perform(as(post("/sale-transactions/confirm"),a).header("Idempotency-Key",UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(Map.of("previewId",p.path("id").asText())))).andReturn().getResponse().getStatus();});
            gate.countDown();assertThat(List.of(exit.get(15,TimeUnit.SECONDS),sale.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(201,409);
        }
        assertThat(jdbc.queryForObject("select (select count(*) from cattle_exit_records where cattle_id=?)+(select count(*) from cattle_sale_items where cattle_id=?)",Integer.class,UUID.fromString(c),UUID.fromString(c))).isEqualTo(1);
    }
}
