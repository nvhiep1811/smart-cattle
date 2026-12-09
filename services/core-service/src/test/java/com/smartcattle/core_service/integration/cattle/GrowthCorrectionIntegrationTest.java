package com.smartcattle.core_service.integration.cattle;

import com.smartcattle.core_service.integration.cattle.GrowthCorrectionTestFixture.Actor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GrowthCorrectionIntegrationTest extends GrowthCorrectionTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void dropOwnedSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void ownerCorrectsWorkerRecordAndReplaysOnlyOnce() throws Exception {
        Actor owner = owner(), worker = worker(owner); UUID cow = cattle(owner);
        UUID id = growth(worker, cow, "2026-01-11T09:00:00", 220);
        var before = call(as(get(route(cow,id)),owner),null,200);
        var body = correction("2026-01-11T09:00:00",230,0);
        int feeds = count("sync_change_logs",owner.farm());
        var after = correct(owner,cow,id,"correct",body,200);
        assertThat(after.path("id").asText()).isEqualTo(id.toString());
        assertThat(after.path("createdBy").asText()).isEqualTo(worker.user().toString());
        assertThat(after.path("createdAt")).isEqualTo(before.path("createdAt"));
        assertThat(after.path("version").asLong()).isEqualTo(1);
        assertThat(after.path("weightKg").decimalValue()).isEqualByComparingTo("230");
        assertThat(after.path("note").isNull()).isTrue();
        assertThat(correct(owner,cow,id,"correct",body,200)).isEqualTo(after);
        assertThat(count("growth_record_corrections",owner.farm())).isEqualTo(1);
        assertThat(count("sync_change_logs",owner.farm())).isEqualTo(feeds+1);
        assertThat(jdbc.queryForObject("select count(*) from cattle_audit_logs where farm_id=? and action='GROWTH_CORRECTION'",
                Integer.class,owner.farm())).isEqualTo(1);
        var history = call(as(get(route(cow,id)+"/corrections"),worker),null,200);
        assertThat(history.at("/items/0/reason").asText()).isEqualTo("Correct scale reading");
        assertThat(history.at("/items/0/actorId").asText()).isEqualTo(owner.user().toString());
        assertThat(history.at("/items/0/previousVersion").asLong()).isZero();
        assertThat(history.at("/items/0/before/weightKg").decimalValue()).isEqualByComparingTo("220");
        assertThat(history.at("/items/0/after/note").isNull()).isTrue();
        assertThat(history.at("/items/0/correctedAt").asText()).endsWith("Z");
        body.put("weightKg",231); correct(owner,cow,id,"correct",body,409);
        correct(worker,cow,id,"own",correction("2026-01-11T09:00:00",240,1),200);
    }
    @Test void deniesOtherWorkerCrossTenantAndReplayAfterRoleDowngrade() throws Exception {
        Actor owner=owner(), worker=worker(owner), other=worker(owner), foreign=owner();
        UUID cow=cattle(owner), id=growth(worker,cow,"2026-01-11T09:00:00",220);
        var body=correction("2026-01-11T09:00:00",230,0);
        correct(other,cow,id,"other",body,403);
        call(as(get(route(cow,id)),other),null,200);
        call(as(get(route(cow,id)+"/corrections"),other),null,403);
        correct(foreign,cow,id,"cross",body,404);
        call(as(get(route(cattle(owner),id)),owner),null,404);
        correct(owner,cow,id,"old-owner",body,200);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",owner.farm(),owner.user());
        correct(owner,cow,id,"old-owner",body,403);
    }
    @Test void rejectsNoOpStaleDuplicateAndTerminalWithoutSideEffects() throws Exception {
        Actor a=owner(); UUID cow=cattle(a), id=growth(a,cow,"2026-01-11T09:00:00",220);
        var noop=correction("2026-01-11T09:00:00",new BigDecimal("220.000"),0); noop.put("note","original");
        correct(a,cow,id,"noop",noop,409);
        correct(a,cow,id,"stale",correction("2026-01-11T09:00:00",230,1),409);
        growth(a,cow,"2026-01-21T09:00:00",240);
        correct(a,cow,id,"duplicate",correction("2026-01-21T09:00:00",230,0),409);
        correct(a,cow,id,"intake",correction("2025-12-31T09:00:00",230,0),400);
        assertThat(count("growth_record_corrections",a.farm())).isZero();
        var body=correction("2026-01-11T09:00:00",230,0);
        var result=correct(a,cow,id,"success",body,200);
        for(String state:List.of("SOLD","EXITED")) {
            jdbc.update("update cattle set status=? where farm_id=? and id=?",state,a.farm(),cow);
            assertThat(correct(a,cow,id,"success",body,200)).isEqualTo(result);
            correct(a,cow,id,state,correction("2026-01-11T09:00:00",240,1),409);
            call(as(get(route(cow,id)+"/corrections"),a),null,200);
        }
        jdbc.update("update cattle set deleted_at=now() where farm_id=? and id=?",a.farm(),cow);
        call(as(get(route(cow,id)),a),null,404);
        correct(a,cow,id,"deleted",body,404);
    }
    @Test void rejectsInvalidBodyHeadersAndPagination() throws Exception {
        Actor a=owner(); UUID cow=cattle(a), id=growth(a,cow,"2026-01-11T09:00:00",220);
        for(String field:List.of("farmId","createdBy","status","version","cattleId","createdAt")) {
            var body=correction("2026-01-11T09:00:00",230,0); body.put(field,"spoof");
            correct(a,cow,id,field,body,400);
        }
        for(var invalid:List.of(Map.entry("weightKg",(Object)0),Map.entry("weightKg",new BigDecimal("1.0001")),
                Map.entry("weightKg",new BigDecimal("1000000000")),Map.entry("reason"," "),Map.entry("reason","r".repeat(1001)),
                Map.entry("note","n".repeat(1001)),Map.entry("expectedVersion",-1),Map.entry("measuredAt","2999-01-01T00:00:00"))) {
            var body=correction("2026-01-11T09:00:00",230,0); body.put(invalid.getKey(),invalid.getValue());
            correct(a,cow,id,UUID.randomUUID().toString(),body,400);
        }
        for(String field:List.of("measuredAt","weightKg","expectedVersion","reason")) {
            var body=correction("2026-01-11T09:00:00",230,0); body.remove(field);
            correct(a,cow,id,field,body,400);
        }
        call(as(patch(route(cow,id)),a),correction("2026-01-11T09:00:00",230,0),400);
        correct(a,cow,id,"x".repeat(129),correction("2026-01-11T09:00:00",230,0),400);
        call(as(get(route(cow,id)+"/corrections").param("size","51"),a),null,400);
        call(as(get(route(cow,id)+"/corrections").param("page","-1"),a),null,400);
    }
}
