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
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WorkTaskLifecycleAuthorizationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    record Actor(UUID user,UUID farm,UUID member,String token) { }
    private Actor owner() throws Exception {
        String name="wa_"+UUID.randomUUID().toString().replace("-","");
        var data=json.readTree(mvc.perform(post("/test/farms").with(r->{r.setRemoteAddr(name);return r;}).contentType("application/json")
                .content(json.writeValueAsString(Map.of("username",name,"email",name+"@example.test","password","StrongPass!123","farmName",name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID farm=UUID.fromString(data.at("/user/memberships/0/farmId").asText()),user=UUID.fromString(data.at("/user/id").asText());
        return new Actor(user,farm,jdbc.queryForObject("select id from farm_memberships where farm_id=? and user_id=?",UUID.class,farm,user),"Bearer "+data.path("token").asText());
    }
    private Actor worker(Actor owner) throws Exception {
        var identity=owner();UUID member=UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",member,owner.farm(),identity.user());
        return new Actor(identity.user(),owner.farm(),member,identity.token());
    }
    private JsonNode send(Actor a,MockHttpServletRequestBuilder r,Object body,int expected) throws Exception {
        return send(a,r,body,expected,UUID.randomUUID().toString());
    }
    private JsonNode send(Actor a,MockHttpServletRequestBuilder r,Object body,int expected,String key) throws Exception {
        String response=mvc.perform(r.header("Authorization",a.token()).header("X-Farm-Id",a.farm()).header("Idempotency-Key",key)
                .contentType("application/json").content(json.writeValueAsString(body))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data");
    }
    private UUID create(Actor owner,UUID member) throws Exception {
        return UUID.fromString(send(owner,post("/work-tasks"),Map.of("title","Inspect","scheduledAt","2026-01-01T08:00:00",
                "dueAt","2026-01-01T09:00:00","busyUntil","2026-01-01T08:30:00","priority","HIGH","assignedMembershipId",member),201).path("id").asText());
    }
    @Test void workerOwnOnlyAndReassignmentRevokesReceiptAccess() throws Exception {
        var owner=owner();var worker=worker(owner);var stranger=worker(owner);UUID id=create(owner,worker.member());String key=UUID.randomUUID().toString();
        send(stranger,post("/work-tasks/"+id+"/start"),Map.of("expectedVersion",0),404);
        send(worker,patch("/work-tasks/"+id),Map.of("expectedVersion",0,"title","Changed"),403);
        send(worker,post("/work-tasks/"+id+"/cancel"),Map.of("expectedVersion",0,"reason","No"),403);
        send(worker,post("/work-tasks/"+id+"/start"),Map.of("expectedVersion",0),200,key);
        send(owner,patch("/work-tasks/"+id),Map.of("expectedVersion",1,"assignedMembershipId",stranger.member()),200);
        send(worker,post("/work-tasks/"+id+"/start"),Map.of("expectedVersion",0),404,key);
        send(worker,get("/work-tasks/"+id),Map.of(),404);
        send(stranger,post("/work-tasks/"+id+"/start"),Map.of("expectedVersion",2),200);
        send(owner,post("/work-tasks/"+id+"/complete"),Map.of("expectedVersion",3,"result","Owner confirmed"),200);
    }
    @Test void rejectsForeignTaskAndDisabledAssigneeAndSourceCompletion() throws Exception {
        var owner=owner();var foreign=owner();UUID id=create(owner,owner.member());
        send(foreign,post("/work-tasks/"+id+"/start"),Map.of("expectedVersion",0),404);
        send(owner,patch("/work-tasks/"+id),Map.of("expectedVersion",0,"assignedMembershipId",foreign.member()),404);
        var worker=worker(owner);jdbc.update("update farm_memberships set status='DISABLED' where id=?",worker.member());
        send(owner,patch("/work-tasks/"+id),Map.of("expectedVersion",0,"assignedMembershipId",worker.member()),409);
        UUID barn=UUID.randomUUID(),care=UUID.randomUUID(),sourceTask=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'B',10,'ACTIVE')",barn,owner.farm());
        jdbc.update("insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,status,created_by) values (?,?,?,'Inspect','2026-01-01','NORMAL','PLANNED',?)",care,owner.farm(),barn,owner.user());
        jdbc.update("insert into work_tasks(id,farm_id,care_schedule_id,scheduled_at,assigned_membership_id,status,created_by) values (?,?,?,'2026-01-01',?,'PLANNED',?)",sourceTask,owner.farm(),care,owner.member(),owner.user());
        send(owner,post("/work-tasks/"+sourceTask+"/start"),Map.of("expectedVersion",0),200);
        send(owner,post("/work-tasks/"+sourceTask+"/complete"),Map.of("expectedVersion",1,"result","Fake actual"),409);
        send(owner,post("/work-tasks/"+sourceTask+"/cancel"),Map.of("expectedVersion",1,"reason","Use source"),409);
        assertThat(jdbc.queryForObject("select count(*) from care_records where farm_id=?",Integer.class,owner.farm())).isZero();
    }
    @Test void listFiltersAreInclusiveValidatedAndCannotExpandWorkerVisibility() throws Exception {
        var owner=owner();var worker=worker(owner);UUID own=create(owner,owner.member()),assigned=create(owner,worker.member());
        send(owner,post("/work-tasks/"+assigned+"/start"),Map.of("expectedVersion",0),200);
        var page=send(owner,get("/work-tasks").param("status","IN_PROGRESS").param("sourceType","STANDALONE")
                .param("from","2026-01-01T08:00:00").param("to","2026-01-01T08:00:00"),Map.of(),200);
        assertThat(page.path("items").size()).isEqualTo(1);assertThat(page.at("/items/0/id").asText()).isEqualTo(assigned.toString());
        send(worker,get("/work-tasks").param("assignedMembershipId",owner.member().toString()),Map.of(),403);
        send(owner,get("/work-tasks").param("status","BOGUS"),Map.of(),400);
        send(owner,get("/work-tasks").param("from","2026-01-02T00:00:00").param("to","2026-01-01T00:00:00"),Map.of(),400);
        assertThat(send(worker,get("/work-tasks"),Map.of(),200).path("items").size()).isEqualTo(1);
    }
}
