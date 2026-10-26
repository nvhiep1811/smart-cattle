package com.smartcattle.core_service.integration.operations.work;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WorkTaskLifecycleIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(UUID user,UUID farm,UUID member,String token) { }

    Actor owner() throws Exception {
        String name="wl_"+UUID.randomUUID().toString().replace("-","");
        var response=mvc.perform(post("/test/farms").with(r->{r.setRemoteAddr(name);return r;})
                .contentType("application/json").content(json.writeValueAsString(Map.of("username",name,"email",name+"@example.test",
                        "password","StrongPass!123","farmName",name)))).andExpect(status().isCreated()).andReturn();
        var data=json.readTree(response.getResponse().getContentAsString()).path("data");
        UUID user=UUID.fromString(data.at("/user/id").asText()),farm=UUID.fromString(data.at("/user/memberships/0/farmId").asText());
        return new Actor(user,farm,jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?",UUID.class,farm,user),"Bearer "+data.path("token").asText());
    }
    JsonNode send(Actor actor,MockHttpServletRequestBuilder builder,String key,Object body,int status) throws Exception {
        var response=mvc.perform(builder.header("Authorization",actor.token()).header("X-Farm-Id",actor.farm())
                .header("Idempotency-Key",key).contentType("application/json").content(body instanceof String s?s:json.writeValueAsString(body)))
                .andExpect(status().is(status)).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).path("data");
    }
    Map<String,Object> createBody(Actor actor) {
        return new HashMap<>(Map.of("title"," Inspect fence ","description"," Farm boundary ","scheduledAt","2026-01-01T08:00:00",
                "dueAt","2026-01-01T09:00:00","busyUntil","2026-01-01T08:30:00","priority","NORMAL","assignedMembershipId",actor.member()));
    }
    JsonNode create(Actor actor) throws Exception { return send(actor,post("/work-tasks"),UUID.randomUUID().toString(),createBody(actor),201); }
    JsonNode command(Actor actor,UUID id,String action,Object body,int expected) throws Exception {
        var route="/work-tasks/"+id+action;
        return send(actor,action.isEmpty()||action.equals("/progress")?patch(route):post(route),UUID.randomUUID().toString(),body,expected);
    }
    @Test void standaloneLifecycleIsVersionedAuditedAndIdempotentWithoutCreatingActuals() throws Exception {
        var a=owner();var task=create(a);UUID id=UUID.fromString(task.path("id").asText());
        assertThat(task.path("sourceType").asText()).isEqualTo("STANDALONE");assertThat(task.path("title").asText()).isEqualTo("Inspect fence");
        command(a,id,"/complete",Map.of("expectedVersion",0,"result","Done"),409);
        String key=UUID.randomUUID().toString();var started=send(a,post("/work-tasks/"+id+"/start"),key,Map.of("expectedVersion",0),200);
        assertThat(started.path("status").asText()).isEqualTo("IN_PROGRESS");assertThat(started.path("version").asLong()).isEqualTo(1);
        assertThat(send(a,post("/work-tasks/"+id+"/start"),key,Map.of("expectedVersion",0),200)).isEqualTo(started);
        command(a,id,"/progress",Map.of("expectedVersion",1,"progressPercent",40,"progressNote","North fence checked"),200);
        command(a,id,"/progress",Map.of("expectedVersion",2,"progressPercent",20,"progressNote","Lower"),409);
        command(a,id,"/complete",Map.of("expectedVersion",1,"result","Done"),409);
        var completed=command(a,id,"/complete",Map.of("expectedVersion",2,"result"," Fence repaired "),200);
        assertThat(completed.path("progressPercent").asInt()).isEqualTo(100);assertThat(completed.path("version").asLong()).isEqualTo(3);
        assertThat(completed.path("result").asText()).isEqualTo("Fence repaired");assertThat(completed.path("completedAt").isTextual()).isTrue();
        command(a,id,"",Map.of("expectedVersion",3,"title","Changed"),409);
        command(a,id,"/cancel",Map.of("expectedVersion",3,"reason","Cancel"),409);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_id=?",Integer.class,a.farm(),id)).isEqualTo(4);
        for(String table:new String[]{"expense_records","care_records","daily_feed_logs","vaccination_records"})
            assertThat(jdbc.queryForObject("select count(*) from "+table+" where farm_id=?",Integer.class,a.farm())).isZero();
    }
    @Test void patchDistinguishesAbsentNullNoopAndResetsOnlyOnRealReassignment() throws Exception {
        var a=owner();var b=owner();UUID other=UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",other,a.farm(),b.user());
        UUID id=UUID.fromString(create(a).path("id").asText());
        command(a,id,"/start",Map.of("expectedVersion",0),200);
        command(a,id,"/progress",Map.of("expectedVersion",1,"progressPercent",40,"progressNote","n".repeat(2000)),200);
        var changed=command(a,id,"",Map.of("expectedVersion",2,"title","Changed"),200);
        assertThat(changed.path("progressPercent").asInt()).isEqualTo(40);assertThat(changed.path("description").asText()).isEqualTo("Farm boundary");
        command(a,id,"",Map.of("expectedVersion",3),409);
        var cleared=command(a,id,"","{\"expectedVersion\":3,\"description\":null}",200);assertThat(cleared.path("description").isNull()).isTrue();
        var reassigned=command(a,id,"",Map.of("expectedVersion",4,"assignedMembershipId",other),200);
        assertThat(reassigned.path("status").asText()).isEqualTo("PLANNED");assertThat(reassigned.path("progressPercent").asInt()).isZero();
        assertThat(reassigned.path("startedAt").isNull()).isTrue();assertThat(reassigned.path("progressNote").isNull()).isTrue();
        command(a,id,"/cancel",Map.of("expectedVersion",5,"reason","No longer needed"),200);
        command(a,id,"/start",Map.of("expectedVersion",6),409);
    }
    @Test void strictInputsRejectCoercionUnknownFieldsAndInvalidDates() throws Exception {
        var a=owner();UUID id=UUID.fromString(create(a).path("id").asText());
        for(String body:new String[]{"{}","{\"expectedVersion\":null}","{\"expectedVersion\":-1}","{\"expectedVersion\":1.5}",
                "{\"expectedVersion\":\"0\"}","{\"expectedVersion\":false}","{\"expectedVersion\":0,\"farmId\":\"x\"}","[]"})
            command(a,id,"/start",body,400);
        for(String field:new String[]{"title","dueAt","priority","assignedMembershipId","scheduledAt"})
            command(a,id,"","{\"expectedVersion\":0,\""+field+"\":null}",400);
        command(a,id,"",Map.of("expectedVersion",0,"descriptionPresent",true),400);
        command(a,id,"",Map.of("expectedVersion",0,"dueAt","2025-01-01T00:00:00"),400);
        command(a,id,"",Map.of("expectedVersion",0,"scheduledAt","2026-01-01T08:00:00Z"),400);
        for(String title:new String[]{" ","x".repeat(201)}) {var body=createBody(a);body.put("title",title);send(a,post("/work-tasks"),UUID.randomUUID().toString(),body,400);}
        command(a,id,"/start",Map.of("expectedVersion",0),200);
        for(int percent:new int[]{-1,100})command(a,id,"/progress",Map.of("expectedVersion",1,"progressPercent",percent,"progressNote","Note"),400);
        command(a,id,"/progress",Map.of("expectedVersion",1,"progressPercent",0,"progressNote","x".repeat(2001)),400);
        command(a,id,"/complete",Map.of("expectedVersion",1,"result"," "),400);
        command(a,id,"/complete",Map.of("expectedVersion",1,"result","x".repeat(2001)),400);
        command(a,id,"/cancel",Map.of("expectedVersion",1,"reason","x".repeat(1001)),400);
        command(a,id,"/progress",Map.of("expectedVersion",1,"progressPercent",99,"progressNote","Valid"),200);
    }
}
