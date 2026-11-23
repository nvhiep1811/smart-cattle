package com.smartcattle.core_service.integration.cattle;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.util.*;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The ear-tag stock (kho thẻ tai): tags bought in, each free, on a live cow, used by a cow gone (never handed out again)
 * or lost. A tag's state follows the herd: a cow registered under its code takes it, a cow sold or exited uses it up.
 */
@SpringBootTest(properties={"spring.flyway.default-schema=ear_tag_verify",
        "spring.jpa.properties.hibernate.default_schema=ear_tag_verify",
        "spring.datasource.hikari.schema=ear_tag_verify","spring.data.redis.database=15"})
@AutoConfigureMockMvc
class EarTagIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(String token,UUID farm,UUID user) {}
    Actor owner() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()",String.class)).isEqualTo("ear_tag_verify");
        String n="tag_"+UUID.randomUUID().toString().replace("-","");
        var d=call(post("/test/farms").with(r->{r.setRemoteAddr(n);return r;}),Map.of("username",n,"email",n+"@example.test","password","StrongPass!123","farmName",n),201);
        return new Actor(d.path("token").asText(),UUID.fromString(d.at("/user/memberships/0/farmId").asText()),UUID.fromString(d.at("/user/id").asText()));
    }
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r,Actor a) {return r.header("Authorization","Bearer "+a.token()).header("X-Farm-Id",a.farm());}
    JsonNode call(MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        if(body!=null)r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }
    JsonNode write(Actor a,String path,Object body,int expected) throws Exception {return call(as(post(path),a).header("Idempotency-Key",UUID.randomUUID()),body,expected);}
    String cattle(Actor a,String code) throws Exception {
        return write(a,"/cattle",Map.of("code",code,"breed","Brahman","sex","MALE","birthDate","2024-01-01","source","Purchased","entryDate","2026-01-01","purchasePrice",1000,"initialWeightKg",200,"initialHealthStatus","HEALTHY"),201).path("id").asText();
    }
    JsonNode tag(JsonNode list,String code) {
        for(JsonNode t:list.path("items")) if(code.equals(t.path("code").asText())) return t;
        throw new AssertionError("no tag "+code);
    }

    @Test void tagsBoughtInAreFreeUntilACowWearsThemAndUsedOnceItLeaves() throws Exception {
        var a=owner();
        var codes=IntStream.rangeClosed(1,10).mapToObj(i->String.format("VN-%04d",i)).toList();
        assertThat(write(a,"/ear-tags",Map.of("codes",codes),200).path("added").asInt()).isEqualTo(10);
        // Adding the same tags again adds nothing.
        assertThat(write(a,"/ear-tags",Map.of("codes",List.of("VN-0001","VN-0011")),200).path("added").asInt()).isEqualTo(1);
        var list=call(as(get("/ear-tags"),a),null,200);
        assertThat(list.path("items")).hasSize(11);
        assertThat(list.at("/counts/FREE").asInt()).isEqualTo(11);

        // A cow registered under a tag wears it; the cow leaving the farm uses the tag up.
        String c=cattle(a,"VN-0001");
        assertThat(tag(call(as(get("/ear-tags"),a),null,200),"VN-0001").path("status").asText()).isEqualTo("ON_CATTLE");
        assertThat(tag(call(as(get("/ear-tags"),a),null,200),"VN-0001").path("cattleId").asText()).isEqualTo(c);
        write(a,"/cattle-exits",Map.of("cattleId",c,"exitType","DEATH","exitedAt","2026-09-01T10:00:00","reason","Chết"),201);
        assertThat(tag(call(as(get("/ear-tags"),a),null,200),"VN-0001").path("status").asText()).isEqualTo("LEFT");

        // A free tag can be written off as lost; a tag a cow wears cannot.
        String lost=tag(list,"VN-0002").path("id").asText();
        write(a,"/ear-tags/"+lost+"/lost",Map.of("note","Rơi khi bấm"),200);
        cattle(a,"VN-0003");
        write(a,"/ear-tags/"+tag(list,"VN-0003").path("id").asText()+"/lost",Map.of("note","x"),409);
        var free=call(as(get("/ear-tags?status=FREE"),a),null,200);
        assertThat(free.path("items")).hasSize(8);
        assertThat(free.at("/counts/LOST").asInt()).isEqualTo(1);
        assertThat(free.at("/counts/LEFT").asInt()).isEqualTo(1);
        assertThat(free.at("/counts/ON_CATTLE").asInt()).isEqualTo(1);
    }

    @Test void aCowAddedWithoutATagFromTheStockPutsItsTagThereWithItsLot() throws Exception {
        var a=owner();
        String c=cattle(a,"NEW-0001");
        UUID lot=UUID.randomUUID();
        jdbc.update("insert into production_batches(id,farm_id,name,start_date,status) values (?,?,'Lứa thử',date '2026-01-01','ACTIVE')",lot,a.farm());
        jdbc.update("update cattle set production_batch_id=? where id=?::uuid",lot,c);
        var worn=tag(call(as(get("/ear-tags"),a),null,200),"NEW-0001");
        assertThat(worn.path("status").asText()).isEqualTo("ON_CATTLE");
        assertThat(worn.path("cattleId").asText()).isEqualTo(c);
        assertThat(worn.path("lotName").asText()).isEqualTo("Lứa thử");
        // A new code for the cow brings its tag too; the old tag is free again.
        jdbc.update("update cattle set code='NEW-0002' where id=?::uuid",c);
        var list=call(as(get("/ear-tags"),a),null,200);
        assertThat(tag(list,"NEW-0002").path("status").asText()).isEqualTo("ON_CATTLE");
        assertThat(tag(list,"NEW-0001").path("status").asText()).isEqualTo("FREE");
        assertThat(tag(list,"NEW-0001").path("lotName").isNull()).isTrue();
    }

    @Test void aTagThatFellOffACowWaitsToBePutBackWithTheSameNumber() throws Exception {
        var a=owner();
        String c=cattle(a,"FALL-1");
        String id=tag(call(as(get("/ear-tags"),a),null,200),"FALL-1").path("id").asText();
        write(a,"/ear-tags/"+id+"/retagged",Map.of(),409);
        var fell=write(a,"/ear-tags/"+id+"/fell",Map.of("note","Rơi ở máng ăn"),200);
        assertThat(fell.path("status").asText()).isEqualTo("NEEDS_REPLACEMENT");
        assertThat(fell.path("fellNote").asText()).isEqualTo("Rơi ở máng ăn");
        write(a,"/ear-tags/"+id+"/fell",Map.of(),409);
        assertThat(write(a,"/ear-tags/"+id+"/retagged",Map.of(),200).path("status").asText()).isEqualTo("ON_CATTLE");
        // A free tag does not fall off; a tag whose cow left stays with it.
        write(a,"/ear-tags",Map.of("codes",List.of("FREE-1")),200);
        write(a,"/ear-tags/"+tag(call(as(get("/ear-tags"),a),null,200),"FREE-1").path("id").asText()+"/fell",Map.of(),409);
        write(a,"/cattle-exits",Map.of("cattleId",c,"exitType","DEATH","exitedAt","2026-09-01T10:00:00","reason","Chết"),201);
        write(a,"/ear-tags/"+id+"/fell",Map.of(),409);
        assertThat(tag(call(as(get("/ear-tags"),a),null,200),"FALL-1").path("status").asText()).isEqualTo("LEFT");
    }

    @Test void onlyTheOwnerAddsTagsAndOtherFarmsSeeNothing() throws Exception {
        var a=owner();var b=owner();
        write(a,"/ear-tags",Map.of("codes",List.of("A-1")),200);
        assertThat(call(as(get("/ear-tags"),b),null,200).path("items")).isEmpty();
        write(b,"/ear-tags/"+tag(call(as(get("/ear-tags"),a),null,200),"A-1").path("id").asText()+"/lost",Map.of(),404);
        write(a,"/ear-tags",Map.of("codes",List.of()),400);
        write(a,"/ear-tags",Map.of("codes",List.of("x".repeat(81))),400);
        write(a,"/ear-tags",Map.of("codes",IntStream.range(0,501).mapToObj(i->"T"+i).toList()),400);
        // Letters, digits and dashes only, starting with a letter or digit; stored in capitals.
        for (String bad : List.of("-A1","A 1","A_1","Á1","A1/2")) write(a,"/ear-tags",Map.of("codes",List.of(bad)),400);
        assertThat(write(a,"/ear-tags",Map.of("codes",List.of(" a-3 ","A-3")),200).path("added").asInt()).isEqualTo(1);
        assertThat(tag(call(as(get("/ear-tags"),a),null,200),"A-3").path("status").asText()).isEqualTo("FREE");
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",a.farm(),a.user());
        write(a,"/ear-tags",Map.of("codes",List.of("A-2")),403);
        assertThat(call(as(get("/ear-tags"),a),null,200).path("items")).hasSize(2);
    }
}
