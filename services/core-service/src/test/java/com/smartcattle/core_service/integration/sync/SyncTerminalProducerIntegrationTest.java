package com.smartcattle.core_service.integration.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SyncTerminalProducerIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    record Actor(String token, UUID farm, UUID user) { }
    private final List<Actor> actors = new ArrayList<>();
    Actor owner() throws Exception {
        String n = "producer_" + UUID.randomUUID().toString().replace("-", "");
        var data = call(post("/test/farms").with(r -> {r.setRemoteAddr(n); return r;}),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        var actor = new Actor(data.path("token").asText(), UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
        actors.add(actor); return actor;
    }
    JsonNode call(MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a, String key) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm()).header("Idempotency-Key", key);
    }
    Map<String,Object> cattleBody() {
        return Map.of("code", "C1", "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY");
    }
    long watermark(Actor a) {return jdbc.queryForObject("select coalesce((select last_sequence from sync_farm_counters where farm_id=?),0)", Long.class, a.farm());}
    @AfterEach void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : actors) {
                for (String table : List.of("sync_change_logs", "sync_farm_counters", "sync_push_receipts", "sale_previews", "cattle_sale_items", "sale_transactions", "sale_plan_items", "sale_plans", "cattle_exit_records", "cattle_batch_memberships",
                        "expense_records", "operations_audit_logs", "cattle_command_receipts", "cattle_audit_logs", "growth_records",
                        "cattle_movement_records", "cattle_intake_records", "cattle", "barns", "production_batches", "farm_subscriptions"))
                    jdbc.update("delete from " + table + " where farm_id=?", a.farm());
                jdbc.update("delete from sync_devices where user_id=?", a.user());
                jdbc.update("delete from farm_memberships where farm_id=?", a.farm());
                jdbc.update("delete from farms where id=?", a.farm());
                jdbc.update("delete from users where id=?", a.user());
            }
        });
    }
    private String cow(Actor a,String code) throws Exception {
        var body=new HashMap<String,Object>(cattleBody()); body.put("code",code);
        return call(as(post("/cattle"),a,code),body,201).path("id").asText();
    }
    @Test void saleReplayAndSecondEventFailureAreAtomic() throws Exception {
        var a=owner();String first=cow(a,"S1"),second=cow(a,"S2");
        var plan=call(as(post("/sale-plans"),a,"plan"),Map.of("name","Linked plan","expectedSaleDate","2026-09-01","items",List.of(
                Map.of("cattleId",first,"expectedWeightKg",300,"expectedPricePerKg",1000,"preparationStatus","READY"),
                Map.of("cattleId",second,"expectedWeightKg",300,"expectedPricePerKg",1000,"preparationStatus","PLANNED"))),201);
        UUID planId=UUID.fromString(plan.path("id").asText());
        Map<String,String> itemIds=new HashMap<>();
        plan.path("items").forEach(item -> itemIds.put(item.path("cattleId").asText(),item.path("id").asText()));
        long baseline=watermark(a);
        var preview=call(as(post("/sale-transactions/preview"),a,"preview"),Map.of("soldAt","2026-09-01T10:00:00","items",List.of(
                Map.of("cattleId",first,"actualWeightKg",300,"pricePerKg",1000,"salePlanItemId",itemIds.get(first)),
                Map.of("cattleId",second,"actualWeightKg",300,"pricePerKg",1000,"salePlanItemId",itemIds.get(second)))),201);
        assertThat(watermark(a)).isEqualTo(baseline);
        var request=Map.of("previewId",preview.path("id").asText());
        String constraint="test_terminal_"+UUID.randomUUID().toString().replace("-","");
        jdbc.execute("alter table sync_change_logs add constraint "+constraint+" check (farm_id <> '"+a.farm()+"'::uuid or entity_id <> '"+second+"'::uuid or payload->>'status' is distinct from 'SOLD')");
        try {
            call(as(post("/sale-transactions/confirm"),a,"confirm"),request,409);
            assertThat(watermark(a)).isEqualTo(baseline);
            assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=? and status='ACTIVE'",Integer.class,a.farm())).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from sale_transactions where farm_id=?",Integer.class,a.farm())).isZero();
            assertThat(jdbc.queryForObject("select sale_transaction_id is null from sale_previews where farm_id=? and id=?",Boolean.class,a.farm(),UUID.fromString(preview.path("id").asText()))).isTrue();
            assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where farm_id=? and effective_to is not null",Integer.class,a.farm())).isZero();
            assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and command_key='confirm'",Integer.class,a.farm())).isZero();
            // The first item's SOLD update occurs before the second event is rejected.
            // Both the child mutation and the unchanged header must survive rollback correctly.
            var afterFailure=call(as(get("/sale-plans/"+planId),a,"read-plan"),null,200);
            assertThat(afterFailure).isEqualTo(plan);
            assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_id=? and action='SALE_CONFIRMED'",
                    Integer.class,a.farm(),planId)).isZero();
        } finally {jdbc.execute("alter table sync_change_logs drop constraint "+constraint);}
        var sale=call(as(post("/sale-transactions/confirm"),a,"confirm"),request,201);
        assertThat(call(as(post("/sale-transactions/confirm"),a,"confirm"),request,201)).isEqualTo(sale);
        assertThat(call(as(post("/sale-transactions/confirm"),a,"different-key"),request,201)).isEqualTo(sale);
        assertThat(watermark(a)).isEqualTo(baseline+2);
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=? and payload->>'status'='SOLD'",Integer.class,a.farm())).isEqualTo(2);
        var afterRetry=call(as(get("/sale-plans/"+planId),a,"read-final-plan"),null,200);
        assertThat(afterRetry.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(afterRetry.path("version").asLong()).isEqualTo(plan.path("version").asLong()+1);
        assertThat(afterRetry.path("items").findValuesAsText("preparationStatus")).containsExactly("SOLD","SOLD");
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_id=? and action='SALE_CONFIRMED'",
                Integer.class,a.farm(),planId)).isEqualTo(1);
    }
    @Test void forbiddenTerminalCommandsDoNotCreateEventsOrConsumePreview() throws Exception {
        var a=owner();var other=owner();String cattle=cow(a,"ACCESS");
        var preview=call(as(post("/sale-transactions/preview"),a,"access-preview"),Map.of("soldAt","2026-09-01T10:00:00","items",List.of(
                Map.of("cattleId",cattle,"actualWeightKg",300,"pricePerKg",1000))),201);
        var saleRequest=Map.of("previewId",preview.path("id").asText());
        var exitRequest=Map.of("cattleId",cattle,"exitType","DEATH","exitedAt","2026-09-01T10:00:00","reason","Unauthorized attempt");
        long baseline=watermark(a),otherBaseline=watermark(other);
        var foreign=new Actor(other.token(),a.farm(),other.user());
        call(as(post("/sale-transactions/confirm"),foreign,"foreign-sale"),saleRequest,403);
        call(as(post("/cattle-exits"),foreign,"foreign-exit"),exitRequest,403);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(),a.farm(),other.user());
        call(as(post("/sale-transactions/confirm"),foreign,"worker-sale"),saleRequest,403);
        call(as(post("/cattle-exits"),foreign,"worker-exit"),exitRequest,403);
        assertThat(watermark(a)).isEqualTo(baseline);
        assertThat(watermark(other)).isEqualTo(otherBaseline);
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?",Long.class,a.farm())).isEqualTo(baseline);
        assertThat(jdbc.queryForObject("select status from cattle where farm_id=? and id=?",String.class,a.farm(),UUID.fromString(cattle))).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select sale_transaction_id is null from sale_previews where farm_id=? and id=?",Boolean.class,
                a.farm(),UUID.fromString(preview.path("id").asText()))).isTrue();
        for(String table:List.of("sale_transactions","cattle_exit_records"))
            assertThat(jdbc.queryForObject("select count(*) from "+table+" where farm_id=?",Integer.class,a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and user_id=?",Integer.class,a.farm(),other.user())).isZero();
    }
    @Test void exitFailureRollsBackThenReplayEmitsNoDuplicate() throws Exception {
        var a=owner();String cattle=cow(a,"E1");long baseline=watermark(a);
        var request=Map.of("cattleId",cattle,"exitType","DEATH","exitedAt","2026-09-01T10:00:00","reason","Recorded death");
        String constraint="test_terminal_"+UUID.randomUUID().toString().replace("-","");
        jdbc.execute("alter table sync_change_logs add constraint "+constraint+" check (farm_id <> '"+a.farm()+"'::uuid or payload->>'status' is distinct from 'EXITED')");
        try {
            call(as(post("/cattle-exits"),a,"exit"),request,409);
            assertThat(watermark(a)).isEqualTo(baseline);
            assertThat(jdbc.queryForObject("select status from cattle where farm_id=? and id=?",String.class,a.farm(),UUID.fromString(cattle))).isEqualTo("ACTIVE");
            assertThat(jdbc.queryForObject("select count(*) from cattle_exit_records where farm_id=?",Integer.class,a.farm())).isZero();
            assertThat(jdbc.queryForObject("select count(*) from cattle_batch_memberships where farm_id=? and effective_to is not null",Integer.class,a.farm())).isZero();
        } finally {jdbc.execute("alter table sync_change_logs drop constraint "+constraint);}
        call(as(post("/cattle-exits"),a,"exit"),request,201);
        call(as(post("/cattle-exits"),a,"exit"),request,201);
        assertThat(watermark(a)).isEqualTo(baseline+1);
        assertThat(jdbc.queryForObject("select payload->>'status' from sync_change_logs where farm_id=? and sequence=?",String.class,a.farm(),baseline+1)).isEqualTo("EXITED");
    }
}
