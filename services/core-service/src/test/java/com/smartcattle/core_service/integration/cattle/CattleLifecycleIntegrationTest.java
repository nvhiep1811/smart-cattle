package com.smartcattle.core_service.integration.cattle;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.util.*;
import java.math.BigDecimal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.AfterEach;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {"spring.flyway.default-schema=phase1c_verify",
        "spring.jpa.properties.hibernate.default_schema=phase1c_verify", "spring.datasource.hikari.schema=phase1c_verify"})
@AutoConfigureMockMvc
class CattleLifecycleIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    private final List<Actor> created = new ArrayList<>();
    @AfterEach
    void cleanupOnlyOwnedFixtures() {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("phase1c_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : created) {
                for (String table : List.of("feed_completeness_confirmations", "batch_feed_revisions", "cattle_batch_memberships", "operations_audit_logs", "expense_records", "cattle_command_receipts", "cattle_audit_logs", "growth_records", "cattle_movement_records",
                        "cattle_intake_records", "cattle", "barns", "production_batches", "farm_subscriptions", "farm_memberships")) {
                    jdbc.update("delete from " + table + " where farm_id=?", a.farm());
                }
                jdbc.update("delete from sync_change_logs where farm_id=?", a.farm());
                jdbc.update("delete from sync_farm_counters where farm_id=?", a.farm());
                jdbc.update("delete from farms where id=?", a.farm());
                jdbc.update("delete from users where id=?", a.user());
            }
        });
    }
    record Actor(String token, UUID farm, UUID user) { }
    Actor owner() throws Exception {
        String name = "c_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = call(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; }),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201);
        Actor actor = new Actor(data.path("token").asText(), UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
        created.add(actor);
        return actor;
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm());
    }
    JsonNode call(MockHttpServletRequestBuilder r, Object body, int statusCode) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(statusCode)).andReturn().getResponse().getContentAsString()).path("data");
    }
    Map<String,Object> cattle(String code) {
        return new HashMap<>(Map.of("code", code, "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
    }
    JsonNode create(Actor a, Map<String,Object> body, String key, int expected) throws Exception {
        return call(as(post("/cattle"), a).header("Idempotency-Key", key), body, expected);
    }
    String barn(Actor a, String name, int capacity) throws Exception {
        return call(as(post("/barns"), a), Map.of("name", name, "capacity", capacity, "status", "ACTIVE"), 201).path("id").asText();
    }
    @Test void intakeIsAtomicAndIdempotentAndLegacyCannotDuplicate() throws Exception {
        Actor a = owner(); var body = cattle("ATOMIC"); String key = UUID.randomUUID().toString();
        JsonNode first = create(a, body, key, 201), replay = create(a, body, key, 201);
        assertThat(replay).isEqualTo(first);
        UUID id = UUID.fromString(first.path("id").asText());
        assertThat(jdbc.queryForObject("select count(*) from cattle_intake_records where cattle_id=?", Integer.class, id)).isEqualTo(1);
        body.put("initialWeightKg", 201); create(a, body, key, 409);
        call(as(post("/cattle/" + id + "/intake"), a).header("Idempotency-Key", "legacy"), Map.of(), 409);
    }
    @Test void mandatoryIntakeAgeAndPositiveWeightAreValidated() throws Exception {
        Actor a = owner(); var body = cattle("INVALID"); body.remove("source"); create(a, body, "missing", 400);
        body = cattle("AGE"); body.remove("birthDate"); create(a, body, "age", 400);
        body.put("estimatedAgeMonths", 12); body.put("initialWeightKg", 0); create(a, body, "zero", 400);
        body.put("initialWeightKg", 210); create(a, body, "valid-age", 201);
    }
    @Test void capacityAndCatalogLifecycleAreProtected() throws Exception {
        Actor a = owner(); String barn = barn(a, "One", 1); var body = cattle("ONE"); body.put("barnId", barn);
        create(a, body, "one", 201); body.put("code", "TWO"); create(a, body, "two", 409);
        call(as(patch("/barns/" + barn), a), Map.of("status", "INACTIVE"), 409);
        call(as(patch("/barns/" + barn), a), Map.of("capacity", 0), 409);
        assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=?", Integer.class, a.farm())).isEqualTo(1);
    }
    @Test void crossTenantReferencesAndReadsAreRejected() throws Exception {
        Actor a = owner(), b = owner(); String other = barn(b, "Other", 10);
        var body = cattle("CROSS"); body.put("barnId", other); create(a, body, "cross", 404);
        call(as(get("/barns/" + other), a), null, 404);
        call(as(get("/cattle"), b).header("unused", "x").header("X-Farm-Id-ignored", a.farm()), null, 200);
        call(get("/cattle").header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", b.farm()), null, 403);
        call(get("/cattle").header("Authorization", "Bearer " + a.token()), null, 400);
    }
    @Test void workerCanWeighButCannotCreateOrReplayOwnerCommands() throws Exception {
        Actor a = owner(); JsonNode cow = create(a, cattle("WORKER"), "owner-key", 201);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=?", a.farm());
        create(a, cattle("WORKER"), "owner-key", 403);
        call(as(post("/barns"), a), Map.of("name", "Denied", "capacity", 10, "status", "ACTIVE"), 403);
        call(as(get("/cattle/" + cow.path("id").asText()), a), null, 200);
        call(as(post("/cattle/" + cow.path("id").asText() + "/growth-records"), a).header("Idempotency-Key", "weight"),
                Map.of("measuredAt", "2026-01-11T09:00:00", "weightKg", 190), 201);
    }
    @Test void workerReadProjectionsNeverExposePurchasePriceAndOwnerKeepsTheOriginalValue() throws Exception {
        Actor a = owner(); String id = create(a, cattle("PRICE"), "price-owner", 201).path("id").asText();
        String[] paths = {"/cattle/" + id, "/cattle", "/cattle/" + id + "/history", "/cattle/" + id + "/history?type=INTAKE"};
        String[] pointers = {"/purchasePrice", "/items/0/purchasePrice", "/items/0/details/purchasePrice", "/items/0/details/purchasePrice"};
        for (int i = 0; i < paths.length; i++)
            assertThat(call(as(get(paths[i]), a), null, 200).at(pointers[i]).decimalValue()).isEqualByComparingTo("1000");
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?", a.farm(), a.user());
        for (int i = 0; i < paths.length; i++) {
            JsonNode price = call(as(get(paths[i]), a), null, 200).at(pointers[i]);
            assertThat(price.isNull() || price.isMissingNode()).as("Worker price at %s", paths[i]).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT purchase_price FROM cattle_intake_records WHERE farm_id=? AND cattle_id=?", BigDecimal.class, a.farm(), UUID.fromString(id)))
                .isEqualByComparingTo("1000");
    }
    @Test void growthUsesImmediatePreviousDateAndPreservesNegativeAdg() throws Exception {
        Actor a = owner(); String id = create(a, cattle("ADG"), "c", 201).path("id").asText();
        JsonNode weight = call(as(post("/cattle/" + id + "/growth-records"), a).header("Idempotency-Key", "w1"),
                Map.of("measuredAt", "2026-01-11T09:00:00", "weightKg", 190), 201);
        assertThat(weight.path("adgKgPerDay").decimalValue()).isEqualByComparingTo("-1");
        JsonNode sameDay = call(as(post("/cattle/" + id + "/growth-records"), a).header("Idempotency-Key", "w2"),
                Map.of("measuredAt", "2026-01-11T10:00:00", "weightKg", 195), 201);
        assertThat(sameDay.path("adgKgPerDay").isNull()).isTrue();
        call(as(get("/cattle/" + id + "/history").param("type", "GROWTH"), a), null, 200);
    }
    @Test void movementIsDedicatedAndUnusedSoftDeleteRetainsCode() throws Exception {
        Actor a = owner(); String one = barn(a, "First", 2), two = barn(a, "Second", 2);
        var body = cattle("MOVE"); body.put("barnId", one);
        String id = create(a, body, "move-c", 201).path("id").asText();
        call(as(post("/cattle/" + id + "/movements"), a).header("Idempotency-Key", "m"),
                Map.of("toBarnId", two, "movedAt", "2026-01-02T10:00:00", "reason", "Allocation"), 201);
        call(as(delete("/cattle/" + id), a).header("Idempotency-Key", "delete-used"), null, 409);
        String unused = create(a, cattle("UNUSED"), "unused", 201).path("id").asText();
        call(as(delete("/cattle/" + unused), a).header("Idempotency-Key", "delete"), null, 200);
        create(a, cattle("UNUSED"), "reuse", 409);
        call(as(post("/cattle/" + unused + "/growth-records"), a).header("Idempotency-Key", "dead"),
                Map.of("measuredAt", "2026-01-11T10:00:00", "weightKg", 195), 404);
    }
    @Test void batchCompletionAndReassignmentAfterGrowthAreRejected() throws Exception {
        Actor a = owner(); String batch = call(as(post("/production-batches"), a),
                Map.of("name", "Batch", "startDate", "2026-01-01", "status", "ACTIVE"), 201).path("id").asText();
        var body = cattle("BATCH"); body.put("productionBatchId", batch); create(a, body, "batch-c", 201);
        call(as(patch("/production-batches/" + batch), a), Map.of("status", "COMPLETED"), 409);
    }
    @Test void boundedListsAndPermittedFarmsOnly() throws Exception {
        Actor a = owner(); create(a, cattle("FIND"), "find", 201);
        JsonNode list = call(as(get("/cattle").param("search", "FIND"), a), null, 200);
        assertThat(list.at("/page/totalElements").asInt()).isEqualTo(1);
        call(as(get("/cattle").param("size", "51"), a), null, 400);
        call(as(get("/barns").param("page", "-1"), a), null, 400);
        JsonNode farms = call(as(get("/farms"), a), null, 200);
        assertThat(farms.at("/page/totalElements").asInt()).isEqualTo(1);
        assertThat(farms.at("/items/0/id").asText()).isEqualTo(a.farm().toString());
    }

    @Test void profileRejectsMassAssignmentAndUpdatesOnlyAllowedFields() throws Exception {
        Actor a=owner(); String id=create(a,cattle("PROFILE"),"create",201).path("id").asText();
        call(as(patch("/cattle/"+id),a).header("Idempotency-Key","status"),Map.of("status","SOLD"),400);
        call(as(patch("/cattle/"+id),a).header("Idempotency-Key","barn"),Map.of("barnId",UUID.randomUUID()),400);
        var updated=call(as(patch("/cattle/"+id),a).header("Idempotency-Key","profile"),
                Map.of("code","RENAMED","breed","Angus","note","Corrected"),200);
        assertThat(updated.path("code").asText()).isEqualTo("RENAMED");
        assertThat(updated.path("status").asText()).isEqualTo("ACTIVE");
    }

    @Test void catalogsDefaultActiveAndSupportBoundedReadsAndPartialUpdates() throws Exception {
        Actor a=owner();
        var barn=call(as(post("/barns"),a),Map.of("name","Default","capacity",3),201);
        assertThat(barn.path("status").asText()).isEqualTo("ACTIVE");
        String id=barn.path("id").asText();
        assertThat(call(as(patch("/barns/"+id),a),Map.of("description","Updated"),200).path("name").asText()).isEqualTo("Default");
        call(as(get("/barns/"+id),a),null,200);
        var batch=call(as(post("/production-batches"),a),Map.of("name","Default","startDate","2026-01-01"),201);
        assertThat(batch.path("status").asText()).isEqualTo("ACTIVE");
        String batchId=batch.path("id").asText();
        call(as(get("/production-batches/"+batchId),a),null,200);
        call(as(patch("/production-batches/"+batchId),a),Map.of("status","COMPLETED"),200);
        var body=cattle("COMPLETED");body.put("productionBatchId",batchId);create(a,body,"completed",409);
        call(as(get("/production-batches").param("size","0"),a),null,400);
        call(as(post("/production-batches"),a),Map.of("name","Bad dates","startDate","2026-02-01","expectedEndDate","2026-01-01"),400);
    }

    @Test void batchCannotBeReassignedAfterGrowthAndForeignBatchIsHidden() throws Exception {
        Actor a=owner(),b=owner();
        String batch=call(as(post("/production-batches"),a),Map.of("name","A","startDate","2026-01-01"),201).path("id").asText();
        String foreign=call(as(post("/production-batches"),b),Map.of("name","B","startDate","2026-01-01"),201).path("id").asText();
        String id=create(a,cattle("BATCH-CHANGE"),"create",201).path("id").asText();
        call(as(patch("/cattle/"+id),a).header("Idempotency-Key","foreign"),Map.of("productionBatchId",foreign),404);
        call(as(post("/cattle/"+id+"/growth-records"),a).header("Idempotency-Key","growth"),
                Map.of("measuredAt","2026-01-02T10:00:00","weightKg",201),201);
        call(as(patch("/cattle/"+id),a).header("Idempotency-Key","batch"),Map.of("productionBatchId",batch),409);
    }

    @Test void soldAndExitedCattleRejectAllNewCommands() throws Exception {
        Actor a=owner(); String barn=barn(a,"Target",5);
        for(String state:List.of("SOLD","EXITED")) {
            String id=create(a,cattle(state),state,201).path("id").asText();
            jdbc.update("update cattle set status=? where farm_id=? and id=?",state,a.farm(),UUID.fromString(id));
            call(as(patch("/cattle/"+id),a).header("Idempotency-Key","edit"),Map.of("note","Denied"),409);
            call(as(delete("/cattle/"+id),a).header("Idempotency-Key","delete"),null,409);
            call(as(post("/cattle/"+id+"/movements"),a).header("Idempotency-Key","move"),
                    Map.of("toBarnId",barn,"movedAt","2026-01-02T10:00:00","reason","Denied"),409);
            call(as(post("/cattle/"+id+"/growth-records"),a).header("Idempotency-Key","weigh"),
                    Map.of("measuredAt","2026-01-02T10:00:00","weightKg",205),409);
        }
    }

    @Test void backdatedWeightsRecomputeSuccessorAndSameTimestampConflicts() throws Exception {
        Actor a=owner(); String id=create(a,cattle("BACKDATED"),"create",201).path("id").asText();
        var later=Map.of("measuredAt","2026-01-21T10:00:00","weightKg",220);
        call(as(post("/cattle/"+id+"/growth-records"),a).header("Idempotency-Key","later"),later,201);
        call(as(post("/cattle/"+id+"/growth-records"),a).header("Idempotency-Key","earlier"),
                Map.of("measuredAt","2026-01-11T10:00:00","weightKg",215),201);
        var rows=call(as(get("/cattle/"+id+"/growth-records"),a),null,200);
        assertThat(rows.at("/items/0/adgKgPerDay").decimalValue()).isEqualByComparingTo("1.5");
        assertThat(rows.at("/items/1/adgKgPerDay").decimalValue()).isEqualByComparingTo("0.5");
        call(as(post("/cattle/"+id+"/growth-records"),a).header("Idempotency-Key","duplicate-date"),later,409);
        var history=call(as(get("/cattle/"+id+"/history").param("size","1"),a),null,200);
        assertThat(history.path("items").size()).isEqualTo(1);
        assertThat(history.at("/page/totalElements").asInt()).isEqualTo(3);
        call(as(get("/cattle/"+id+"/history").param("type","INVALID"),a),null,400);
    }

    @Test void filtersApplyBeforePaginationWithoutLeakingOtherFarms() throws Exception {
        Actor a=owner(),b=owner();String barn=barn(a,"Filter",5);
        var first=cattle("FILTER-A");first.put("barnId",barn);create(a,first,"first",201);
        create(a,cattle("FILTER-B"),"second",201); create(b,cattle("FILTER-A"),"other",201);
        var rows=call(as(get("/cattle").param("barnId",barn).param("breed","Brahman").param("status","ACTIVE")
                .param("minAgeMonths","20").param("maxAgeMonths","40"),a),null,200);
        assertThat(rows.at("/page/totalElements").asInt()).isEqualTo(1);
        assertThat(rows.at("/items/0/code").asText()).isEqualTo("FILTER-A");
        assertThat(call(as(get("/cattle").param("search","%"),a),null,200).path("items").size()).isZero();
        call(as(get("/cattle").param("minAgeMonths","40").param("maxAgeMonths","20"),a),null,400);
    }

    @Test void concurrentCapacityAllocationAllowsOnlyOneCattle() throws Exception {
        Actor a=owner();String barn=barn(a,"Concurrent",1);
        var one=cattle("RACE-1");one.put("barnId",barn);var two=cattle("RACE-2");two.put("barnId",barn);
        var results=concurrently(()->rawCreate(a,one,"one"),()->rawCreate(a,two,"two"));
        assertThat(results.stream().map(r->r.getStatus()).toList()).containsExactlyInAnyOrder(201,409);
        assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
    }

    @Test void concurrentSameKeyReplaysOneCommittedResult() throws Exception {
        Actor a=owner();var body=cattle("IDEMPOTENT");
        var results=concurrently(()->rawCreate(a,body,"same"),()->rawCreate(a,body,"same"));
        assertThat(results.stream().map(r->r.getStatus()).toList()).containsOnly(201);
        assertThat(json.readTree(results.get(0).getContentAsString())).isEqualTo(json.readTree(results.get(1).getContentAsString()));
        assertThat(jdbc.queryForObject("select count(*) from cattle_intake_records where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?",Integer.class,a.farm())).isEqualTo(1);
    }

    @Test void disabledMembershipAndSuperAdminNeverBypassScope() throws Exception {
        Actor a=owner(),b=owner();var body=cattle("DISABLED");create(a,body,"key",201);
        jdbc.update("update users set platform_role='SUPER_ADMIN' where id=?",a.user());
        call(get("/cattle").header("Authorization","Bearer "+a.token()).header("X-Farm-Id",b.farm()),null,403);
        jdbc.update("update farm_memberships set status='DISABLED' where farm_id=?",a.farm());
        create(a,body,"key",403);
        assertThat(call(as(get("/farms"),a),null,200).path("items").size()).isZero();
    }

    @Test void databaseRejectsMissingIntakeAndCrossFarmCompositeReference() throws Exception {
        Actor a=owner(),b=owner();String barn=barn(b,"Other",3);
        var tx=new TransactionTemplate(transactions);
        assertThatThrownBy(()->tx.executeWithoutResult(s->
                jdbc.update("insert into cattle(id,farm_id,code,breed,sex,birth_date) values (?,?,?,'Brahman','MALE','2024-01-01')",
                        UUID.randomUUID(),a.farm(),"MISSING-INTAKE"))).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(()->tx.executeWithoutResult(s->
                jdbc.update("insert into cattle(id,farm_id,code,breed,sex,birth_date,barn_id) values (?,?,?,'Brahman','MALE','2024-01-01',?)",
                        UUID.randomUUID(),a.farm(),"CROSS-FK",UUID.fromString(barn)))).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=?",Integer.class,a.farm())).isZero();
    }

    private MockHttpServletResponse rawCreate(Actor a,Map<String,Object> body,String key) throws Exception {
        return mvc.perform(as(post("/cattle"),a).header("Idempotency-Key",key).contentType("application/json")
                .content(json.writeValueAsString(body))).andReturn().getResponse();
    }
    @Test void intakeHistoryRemainsImmutableAfterProfileEditAndMovement() throws Exception {
        Actor a=owner();String id=create(a,cattle("INTAKE-SNAPSHOT"),"create",201).path("id").asText();
        var before=call(as(get("/cattle/"+id+"/history").param("type","INTAKE"),a),null,200).at("/items/0/details");
        call(as(patch("/cattle/"+id),a).header("Idempotency-Key","edit"),Map.of("breed","Angus","code","CORRECTED"),200);
        String target=barn(a,"History",2);
        call(as(post("/cattle/"+id+"/movements"),a).header("Idempotency-Key","move"),
                Map.of("toBarnId",target,"movedAt","2026-01-02T10:00:00","reason","Move"),201);
        var after=call(as(get("/cattle/"+id+"/history").param("type","INTAKE"),a),null,200).at("/items/0/details");
        assertThat(after).isEqualTo(before);
        assertThat(after.path("cattleId").asText()).isEqualTo(id);
        assertThat(after.has("barnId")).isFalse();
        assertThat(after.path("initialWeightKg").decimalValue()).isEqualByComparingTo("200");
    }
    @Test void growthAtIntakeMidnightTakesPrecedenceOverBaseline() throws Exception {
        Actor a=owner();String id=create(a,cattle("MIDNIGHT"),"create",201).path("id").asText();
        call(as(post("/cattle/"+id+"/growth-records"),a).header("Idempotency-Key","midnight"),
                Map.of("measuredAt","2026-01-01T00:00:00","weightKg",210),201);
        var next=call(as(post("/cattle/"+id+"/growth-records"),a).header("Idempotency-Key","next"),
                Map.of("measuredAt","2026-01-02T00:00:00","weightKg",220),201);
        assertThat(next.path("adgKgPerDay").decimalValue()).isEqualByComparingTo("10");
    }
    @Test void userDisabledWhileWaitingForFarmLockCannotReplayCommand() throws Exception {
        Actor a=owner();var body=cattle("LOCK-AUTH");create(a,body,"receipt",201);
        try(var connection=Objects.requireNonNull(jdbc.getDataSource()).getConnection();
                var pool=Executors.newSingleThreadExecutor()) {
            connection.setAutoCommit(false);
            try(var lock=connection.prepareStatement("select id from farms where id=? for update")) {
                lock.setObject(1,a.farm());lock.executeQuery().close();
            }
            var future=pool.submit(()->rawCreate(a,body,"receipt"));
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
                boolean waiting=false;
                while(System.nanoTime()<deadline) {
                    waiting=Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "select exists(select 1 from pg_stat_activity where datname=current_database() and wait_event_type='Lock' and query like 'SELECT id FROM farms WHERE id=%FOR UPDATE%')",Boolean.class));
                    if(waiting) break;
                    Thread.sleep(20);
                }
                assertThat(waiting).as("command reached locked farm after initial authorization").isTrue();
                try(var disable=connection.prepareStatement("update users set enabled=false where id=?")) {
                    disable.setObject(1,a.user());disable.executeUpdate();
                }
                connection.commit();
                assertThat(future.get(10,TimeUnit.SECONDS).getStatus()).isEqualTo(403);
            } finally {
                connection.rollback();
            }
        }
    }
    private <T> List<T> concurrently(Callable<T> first,Callable<T> second) throws Exception {
        try(var pool=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            var a=pool.submit(()->{start.await();return first.call();});
            var b=pool.submit(()->{start.await();return second.call();});
            start.countDown();
            return List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));
        }
    }
}
