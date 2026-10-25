package com.smartcattle.core_service.integration.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.sync.journal.SyncCoreChangePublisher;
import java.util.ArrayList;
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
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SyncCoreProducerIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SyncCoreChangePublisher publisher;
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
                for (String table : List.of("sync_change_logs", "sync_farm_counters", "sync_push_receipts", "cattle_batch_memberships",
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
    @Test void publisherRequiresExistingTransaction() {
        assertThatThrownBy(() -> publisher.deletedCattle(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
    @Test void unauthorizedFarmDoesNotEmitEvents() throws Exception {
        var a=owner();var b=owner();
        var foreign=new Actor(b.token(),a.farm(),b.user());
        call(as(post("/cattle"),foreign,"forbidden"),cattleBody(),403);
        assertThat(watermark(a)).isZero();assertThat(watermark(b)).isZero();
    }
    @Test void pushGrowthAndReplayEmitExactlyOneEvent() throws Exception {
        var a=owner();String cow=call(as(post("/cattle"),a,"cow"),cattleBody(),201).path("id").asText();
        var device=call(as(post("/sync/devices"),a,"device"),Map.of("installationId",UUID.randomUUID(),"platform","ANDROID","appVersion","1.0"),200).path("id").asText();
        long baseline=watermark(a);
        var body=Map.of("deviceId",device,"operations",List.of(Map.of("operationId",UUID.randomUUID(),"type","GROWTH_RECORD_CREATE","entityId",cow,
                "payload",Map.of("measuredAt","2026-03-01T08:00:00","weightKg",240))));
        assertThat(call(as(post("/sync/push"),a,"push"),body,200).at("/results/0/status").asText()).isEqualTo("APPLIED");
        assertThat(call(as(post("/sync/push"),a,"replay"),body,200).at("/results/0/status").asText()).isEqualTo("REPLAYED");
        assertThat(watermark(a)).isEqualTo(baseline+1);
        assertThat(jdbc.queryForObject("select count(*) from growth_records where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
    }
    @Test void cattleCreateUpdateDeleteAndReplayKeepImmutableEvents() throws Exception {
        var a=owner(); var cow=call(as(post("/cattle"),a,"create"),cattleBody(),201);
        assertThat(watermark(a)).isEqualTo(1);
        call(as(post("/cattle"),a,"create"),cattleBody(),201);
        assertThat(watermark(a)).isEqualTo(1);
        String id=cow.path("id").asText();
        call(as(patch("/cattle/"+id),a,"edit"),Map.of("code","C2"),200);
        assertThat(jdbc.queryForObject("select payload->>'code' from sync_change_logs where farm_id=? and sequence=1",String.class,a.farm())).isEqualTo("C1");
        assertThat(jdbc.queryForObject("select payload->>'code' from sync_change_logs where farm_id=? and sequence=2",String.class,a.farm())).isEqualTo("C2");
        assertThat(jdbc.queryForObject("select jsonb_exists(payload,'purchasePrice') from sync_change_logs where farm_id=? and sequence=1",Boolean.class,a.farm())).isFalse();
        assertThat(jdbc.queryForObject("select changed_by from sync_change_logs where farm_id=? and sequence=1",UUID.class,a.farm())).isEqualTo(a.user());
        call(as(delete("/cattle/"+id),a,"delete"),null,200);
        call(as(delete("/cattle/"+id),a,"delete"),null,200);
        assertThat(watermark(a)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select operation='DELETE' and payload is null from sync_change_logs where farm_id=? and sequence=3",Boolean.class,a.farm())).isTrue();
    }
    @Test void catalogMoveAndGrowthProduceOnlyTheirOwnProjections() throws Exception {
        var a=owner();
        String barn=call(as(post("/barns"),a,"barn"),Map.of("name","B1","capacity",10),201).path("id").asText();
        call(as(patch("/barns/"+barn),a,"barn-edit"),Map.of("name","B2"),200);
        String batch=call(as(post("/production-batches"),a,"batch"),Map.of("name","P1","startDate","2026-01-01"),201).path("id").asText();
        call(as(patch("/production-batches/"+batch),a,"batch-edit"),Map.of("name","P2"),200);
        String cow=call(as(post("/cattle"),a,"cow"),cattleBody(),201).path("id").asText();
        call(as(post("/cattle/"+cow+"/movements"),a,"move"),Map.of("toBarnId",barn,"movedAt","2026-02-01T08:00:00","reason","Move"),201);
        var growth=Map.of("measuredAt","2026-03-01T08:00:00","weightKg",250);
        call(as(post("/cattle/"+cow+"/growth-records"),a,"weight"),growth,201);
        call(as(post("/cattle/"+cow+"/growth-records"),a,"weight"),growth,201);
        assertThat(watermark(a)).isEqualTo(7);
        assertThat(jdbc.queryForObject("select payload->>'barnId' from sync_change_logs where farm_id=? and sequence=6",String.class,a.farm())).isEqualTo(barn);
        assertThat(jdbc.queryForObject("select entity_type from sync_change_logs where farm_id=? and sequence=7",String.class,a.farm())).isEqualTo("GROWTH_RECORD");
    }
    @Test void failedJournalRollsBackEntireIntakeAndCanRetrySameKey() throws Exception {
        var a=owner(); String constraint="test_producer_"+UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("alter table sync_change_logs add constraint "+constraint+" check (farm_id <> '"+a.farm()+"'::uuid)");
        try {
            call(as(post("/cattle"),a,"retry"),cattleBody(),409);
            assertThat(watermark(a)).isZero();
            for (String table:List.of("cattle","cattle_intake_records","expense_records","cattle_audit_logs","cattle_command_receipts"))
                assertThat(jdbc.queryForObject("select count(*) from "+table+" where farm_id=?",Integer.class,a.farm())).isZero();
        } finally {jdbc.execute("alter table sync_change_logs drop constraint "+constraint);}
        call(as(post("/cattle"),a,"retry"),cattleBody(),201);
        assertThat(watermark(a)).isEqualTo(1);
    }
}
