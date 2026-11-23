package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.flyway.default-schema=lot_economics_verify",
        "spring.jpa.properties.hibernate.default_schema=lot_economics_verify",
        "spring.datasource.hikari.schema=lot_economics_verify","spring.data.redis.database=15"})
@AutoConfigureMockMvc
class LotEconomicsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(String token,UUID farm,UUID user) {}
    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("lot_economics_verify");
        String n="econ_"+UUID.randomUUID().toString().replace("-","");
        var d=call(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;}),Map.of("username",n,"email",n+"@example.test","password","StrongPass!123","farmName",n),201);
        return new Actor(d.path("token").asText(),UUID.fromString(d.at("/user/memberships/0/farmId").asText()),UUID.fromString(d.at("/user/id").asText()));
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Actor a) {return r.header("Authorization","Bearer "+a.token()).header("X-Farm-Id",a.farm());}
    JsonNode call(MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        if(body!=null)r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    record Worker(String token,UUID farm,UUID member) {}
    Worker worker(Actor a) throws Exception {
        var w=owner();UUID member=UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",member,a.farm(),w.user());
        return new Worker(w.token(),a.farm(),member);
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Worker w) {return r.header("Authorization","Bearer "+w.token()).header("X-Farm-Id",w.farm());}
    JsonNode write(Actor a,String path,Object body) throws Exception {return call(as(post(path),a).header("Idempotency-Key",UUID.randomUUID()),body,201);}
    UUID cattle(Actor a,UUID lot,int kg,int price) throws Exception {
        UUID id=UUID.fromString(write(a,"/cattle",Map.of("code","E"+UUID.randomUUID().toString().substring(0,6),"breed","Brahman","sex","MALE","birthDate","2024-01-01",
                "source","Purchased","entryDate","2026-09-01","purchasePrice",price,"initialWeightKg",kg,"initialHealthStatus","HEALTHY")).path("id").asText());
        jdbc.update("update cattle_batch_memberships set production_batch_id=?,effective_from='2026-09-01' where cattle_id=?",lot,id);
        jdbc.update("update cattle set production_batch_id=? where id=?",lot,id);
        return id;
    }
    void expense(Actor a,UUID cow,UUID lot,String category,int amount,String day) {
        jdbc.update("insert into expense_records(id,farm_id,cattle_id,production_batch_id,category,amount,incurred_date,description,created_by,status) values (?,?,?,?,?,?,?::date,'Test',?,'ACTIVE')",
                UUID.randomUUID(),a.farm(),cow,lot,category,amount,day,a.user());
    }
    JsonNode cow(JsonNode economics,UUID id) {
        for(JsonNode c:economics.path("cows")) if(c.path("cattleId").asText().equals(id.toString())) return c;
        throw new AssertionError("cow not listed");
    }

    @Test void eachCowCarriesItsOwnNumbersAndTheSoldPriceGoesIntoTheHistory() throws Exception {
        var a=owner();
        UUID lot=UUID.randomUUID();
        jdbc.update("insert into production_batches(id,farm_id,name,start_date,status) values (?,?,'Vỗ béo · 01/09/2026','2026-09-01','ACTIVE')",lot,a.farm());
        UUID kept=cattle(a,lot,250,20_000_000),sold=cattle(a,lot,270,21_000_000);
        write(a,"/cattle/"+kept+"/growth-records",Map.of("measuredAt","2026-09-21T07:00:00","weightKg",266));
        // Shared by the cows in the lot that day; a cow's own medicine is its own.
        expense(a,null,lot,"FEED",1_000_000,"2026-09-11");
        expense(a,kept,null,"TREATMENT",300_000,"2026-09-15");
        var preview=write(a,"/sale-transactions/preview",Map.of("soldAt","2026-09-30T08:00:00","items",List.of(Map.of("cattleId",sold,"actualWeightKg",300,"pricePerKg",80_000))));
        write(a,"/sale-transactions/confirm",Map.of("previewId",preview.path("id").asText()));
        expense(a,null,lot,"FEED",400_000,"2026-10-05");

        // Age at sale: a cow's birth date, else the one its age at intake gives (entry date minus that age).
        jdbc.update("update cattle set birth_date=null, estimated_age_months=10 where id=?",sold);

        JsonNode e=call(as(get("/production-batches/"+lot+"/economics"),a),null,200);
        assertThat(e.path("lotName").asText()).isEqualTo("Vỗ béo · 01/09/2026");
        assertThat(cow(e,kept).path("bornOn").asText()).isEqualTo("2024-01-01");
        assertThat(cow(e,sold).path("bornOn").asText()).isEqualTo("2025-11-01");
        // No feed logged for the lot yet: feed per kg gained is not told.
        assertThat(e.path("feedKg").decimalValue()).isEqualByComparingTo("0");
        assertThat(e.path("cows")).hasSize(2);
        JsonNode k=cow(e,kept);
        assertThat(k.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(k.path("purchasePrice").decimalValue()).isEqualByComparingTo("20000000");
        assertThat(k.path("intakeWeightKg").decimalValue()).isEqualByComparingTo("250");
        assertThat(k.path("lastWeightKg").decimalValue()).isEqualByComparingTo("266");
        assertThat(k.path("adgKgPerDay").decimalValue()).isEqualByComparingTo("0.80");
        assertThat(k.path("directCost").decimalValue()).isEqualByComparingTo("300000");
        assertThat(k.path("sharedCost").decimalValue()).isEqualByComparingTo("900000");
        assertThat(k.path("saleAmount").isNull()).isTrue();
        JsonNode s=cow(e,sold);
        assertThat(s.path("status").asText()).isEqualTo("SOLD");
        assertThat(s.path("soldOn").asText()).isEqualTo("2026-09-30");
        assertThat(s.path("saleWeightKg").decimalValue()).isEqualByComparingTo("300");
        assertThat(s.path("salePricePerKg").decimalValue()).isEqualByComparingTo("80000");
        assertThat(s.path("saleAmount").decimalValue()).isEqualByComparingTo("24000000");
        assertThat(s.path("sharedCost").decimalValue()).isEqualByComparingTo("500000");
        assertThat(s.path("adgKgPerDay").isNull()).isTrue();
        // The farm's sales by lot: what this lot sold at, that year.
        JsonNode p=e.path("priceHistory").get(0);
        assertThat(p.path("lotId").asText()).isEqualTo(lot.toString());
        assertThat(p.path("heads").asInt()).isEqualTo(1);
        assertThat(p.path("avgPricePerKg").decimalValue()).isEqualByComparingTo("80000");
        assertThat(p.path("soldOn").asText()).isEqualTo("2026-09-30");

        call(as(get("/production-batches/"+lot+"/economics"),owner()),null,404);
    }

    @Test void aLotEndsByItselfWhenItsLastCowIsSoldOrExited() throws Exception {
        var a=owner();
        UUID lot=UUID.randomUUID();
        jdbc.update("insert into production_batches(id,farm_id,name,start_date,status) values (?,?,'Vỗ béo · 01/09/2026','2026-09-01','ACTIVE')",lot,a.farm());
        UUID first=cattle(a,lot,250,20_000_000),second=cattle(a,lot,260,20_000_000),third=cattle(a,lot,270,20_000_000);
        var preview=write(a,"/sale-transactions/preview",Map.of("soldAt","2026-09-30T08:00:00","items",List.of(
                Map.of("cattleId",first,"actualWeightKg",300,"pricePerKg",80_000),Map.of("cattleId",second,"actualWeightKg",310,"pricePerKg",80_000))));
        write(a,"/sale-transactions/confirm",Map.of("previewId",preview.path("id").asText()));
        // One cow is still in the lot: it keeps running.
        assertThat(jdbc.queryForObject("select status from production_batches where id=?",String.class,lot)).isEqualTo("ACTIVE");
        write(a,"/cattle-exits",Map.of("cattleId",third,"exitType","CULLED","exitedAt","2026-10-02T09:00:00","reason","Tiêu huỷ"));
        assertThat(jdbc.queryForObject("select status from production_batches where id=?",String.class,lot)).isEqualTo("COMPLETED");
        assertThat(call(as(get("/production-batches/"+lot+"/economics"),a),null,200).path("status").asText()).isEqualTo("COMPLETED");
    }

    @Test void theOwnerHandsTheSaleRunToAWorkerAndTheSaleSetsTheLotsEconomics() throws Exception {
        var a=owner();var mai=worker(a);
        UUID lot=UUID.randomUUID();
        jdbc.update("insert into production_batches(id,farm_id,name,start_date,status) values (?,?,'Vỗ béo · 01/09/2026','2026-09-01','ACTIVE')",lot,a.farm());
        UUID one=cattle(a,lot,250,20_000_000),two=cattle(a,lot,260,20_000_000);
        String today=LocalDateTime.now().toLocalDate().toString();
        JsonNode plan=write(a,"/sale-plans",Map.of("name","Xuất bán Vỗ béo · 01/09/2026","expectedSaleDate",today,"items",List.of(
                Map.of("cattleId",one,"expectedWeightKg",300,"expectedPricePerKg",80_000,"preparationStatus","PLANNED"),
                Map.of("cattleId",two,"expectedWeightKg",310,"expectedPricePerKg",80_000,"preparationStatus","PLANNED"))));
        String planId=plan.path("id").asText();
        var give=Map.of("membershipId",mai.member(),"at",LocalDateTime.now().plusMinutes(10).truncatedTo(ChronoUnit.MINUTES).toString());
        JsonNode weigh=call(as(post("/sale-plans/"+planId+"/weigh-task"),a).header("Idempotency-Key",UUID.randomUUID()),give,201);
        String task=weigh.path("workTaskId").asText();
        assertThat(weigh.path("status").asText()).isEqualTo("PLANNED");
        call(as(post("/sale-plans/"+planId+"/weigh-task"),a).header("Idempotency-Key",UUID.randomUUID()),give,409);
        assertThat(call(as(get("/sale-plans/"+planId+"/weigh-task"),a),null,200).path("workTaskId").asText()).isEqualTo(task);
        // The worker's task: Cân & giao bò, its cows named, each cow its full readings (Cập nhật thông số) — never a
        // weight typed alone (the run itself is covered with its readings in TaskAcceptanceIntegrationTest).
        JsonNode spec=call(as(get("/work-task-specs?taskIds="+task),mai),null,200).get(0);
        assertThat(spec.path("taskType").asText()).isEqualTo("sell");
        assertThat(spec.path("evidence")).isEmpty();
        assertThat(call(as(get("/work-tasks/"+task+"/targets"),mai),null,200).findValuesAsText("cattleId")).containsExactlyInAnyOrder(one.toString(),two.toString());
        long v=call(as(get("/work-tasks/"+task),a),null,200).path("version").asLong();
        call(as(post("/work-tasks/"+task+"/start"),mai).header("Idempotency-Key",UUID.randomUUID()),Map.of("expectedVersion",v),200);
        call(as(post("/work-tasks/"+task+"/targets/"+one),mai).header("Idempotency-Key",UUID.randomUUID()),Map.of("items",List.of(Map.of("index",0,"value",302))),400);

        // The sale at the weights and the final price: the lot has no cow left and ends.
        var items=new ArrayList<Map<String,Object>>();
        for(var w:List.of(Map.entry(one,302),Map.entry(two,315))) items.add(Map.of("cattleId",w.getKey().toString(),"actualWeightKg",w.getValue(),"pricePerKg",81_000));
        var preview=write(a,"/sale-transactions/preview",Map.of("soldAt",LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString(),"buyerInfo","Lò mổ Đức Trọng","items",items));
        write(a,"/sale-transactions/confirm",Map.of("previewId",preview.path("id").asText()));
        assertThat(jdbc.queryForObject("select status from production_batches where id=?",String.class,lot)).isEqualTo("COMPLETED");
        JsonNode e=call(as(get("/production-batches/"+lot+"/economics"),a),null,200);
        assertThat(cow(e,two).path("saleWeightKg").decimalValue()).isEqualByComparingTo("315");
        assertThat(e.at("/priceHistory/0/avgPricePerKg").decimalValue()).isEqualByComparingTo("81000");
    }

    @Test void eachCowAndItsLotKeepATimestampedHistoryNotOnlyIllness() throws Exception {
        var a=owner();var mai=worker(a);
        UUID lot=UUID.randomUUID();
        jdbc.update("insert into production_batches(id,farm_id,name,start_date,status) values (?,?,'Vỗ béo · 01/09/2026','2026-09-01','ACTIVE')",lot,a.farm());
        UUID one=cattle(a,lot,250,20_000_000),two=cattle(a,lot,260,20_000_000);
        write(a,"/cattle/"+one+"/growth-records",Map.of("measuredAt","2026-09-21T07:00:00","weightKg",266));
        write(a,"/cattle/"+two+"/growth-records",Map.of("measuredAt","2026-09-21T07:10:00","weightKg",280));
        call(as(post("/health-records"),mai).header("Idempotency-Key",UUID.randomUUID()),Map.of("cattleId",one,"observedAt","2026-09-22T08:00:00",
                "symptoms","Bỏ ăn","severity","MODERATE"),201);
        var preview=write(a,"/sale-transactions/preview",Map.of("soldAt","2026-09-30T08:00:00","items",List.of(Map.of("cattleId",one,"actualWeightKg",300,"pricePerKg",80_000))));
        write(a,"/sale-transactions/confirm",Map.of("previewId",preview.path("id").asText()));

        // The cow: every weighing, report and its sale with its time, newest first, back to its intake.
        JsonNode cow=call(as(get("/cattle/"+one+"/log"),a),null,200);
        assertThat(cow.findValuesAsText("kind")).containsSubsequence("SALE","REPORT","WEIGH","INTAKE");
        assertThat(cow.get(0).path("title").asText()).contains("300").contains("80.000");
        assertThat(cow.findValuesAsText("title")).anyMatch(t->t.contains("266"));
        assertThat(cow.findValuesAsText("by")).anyMatch(b->!b.isBlank());
        // The lot: who came in, each weighing day, reports, the sale.
        JsonNode lotLog=call(as(get("/production-batches/"+lot+"/log"),a),null,200);
        assertThat(lotLog.findValuesAsText("kind")).containsSubsequence("SALE","REPORT","WEIGH","JOIN");
        JsonNode weigh=StreamSupport(lotLog).filter(x->x.path("kind").asText().equals("WEIGH")).findFirst().orElseThrow();
        assertThat(weigh.path("title").asText()).contains("2 con").contains("273");
        call(as(get("/cattle/"+one+"/log"),owner()),null,404);
    }

    static java.util.stream.Stream<JsonNode> StreamSupport(JsonNode n) {return java.util.stream.StreamSupport.stream(n.spliterator(),false);}
}
