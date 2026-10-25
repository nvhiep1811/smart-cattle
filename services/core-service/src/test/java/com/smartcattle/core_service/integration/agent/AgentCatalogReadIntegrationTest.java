package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentCatalogReadIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @TestConfiguration
    static class PlannerFixture {
        @Bean @Primary AgentIntentPlanner catalogPlannerFixture() {
            return prompt -> {
                String[] parts = prompt.split(" ");
                return new AgentIntent(ReplyKind.READ, parts[0], parts.length == 2 ? parts[1] : null,
                        null, null, null, null, null);
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    record Actor(UUID user, UUID farm, String bearer) { }

    private Actor owner() throws Exception {
        String name = "catalog_" + UUID.randomUUID().toString().replace("-", "");
        var data = json.readTree(mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        return new Actor(UUID.fromString(data.at("/user/id").asText()),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()), "Bearer " + data.path("token").asText());
    }

    private UUID conversation(Actor actor) throws Exception {
        return UUID.fromString(json.readTree(mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).at("/data/id").asText());
    }

    private JsonNode ask(Actor actor, UUID conversation, String prompt, int expected) throws Exception {
        return json.readTree(mvc.perform(post("/agent/conversations/" + conversation + "/messages")
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                        .header("Idempotency-Key", AgentRetryTestFixtures.key()).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", prompt))))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    private UUID barn(Actor actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status,description) VALUES (?,?,?,30,'ACTIVE','PRIVATE_NOTE')",
                id, actor.farm(), "Barn " + id);
        return id;
    }

    @Test
    void catalogListCapsAtTenAndProjectsFields() throws Exception {
        Actor actor = owner();
        for (int i = 0; i < 12; i++) {
            barn(actor);
            jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,status,note) VALUES (?,?,?,'2026-01-01','ACTIVE','PRIVATE_NOTE')",
                    UUID.randomUUID(), actor.farm(), "Batch " + i);
        }
        UUID conversation = conversation(actor);
        for (String tool : new String[]{"barn.list", "production_batch.list"}) {
            var reply = ask(actor, conversation, tool, 201);
            assertThat(reply.at("/data/items").size()).isEqualTo(10);
            assertThat(reply.at("/data/page/totalElements").asLong()).isEqualTo(12);
            assertThat(reply.path("sources").size()).isEqualTo(10);
            assertThat(reply.path("data").toString()).doesNotContain("PRIVATE_NOTE", "description", "note", "farmId", "createdAt");
        }
    }

    @Test
    void catalogReadRejectsOtherFarm() throws Exception {
        Actor owner = owner();
        Actor outsider = owner();
        UUID id = barn(outsider);
        UUID conversation = conversation(owner);
        ask(owner, conversation, "barn.get " + id, 404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, conversation)).isZero();
    }

    @Test
    void catalogReadPreservesWorkerAndAdminBoundaries() throws Exception {
        Actor owner = owner();
        Actor identity = owner();
        UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                membership, owner.farm(), identity.user());
        Actor worker = new Actor(identity.user(), owner.farm(), identity.bearer());
        UUID id = barn(owner);
        UUID conversation = conversation(worker);
        assertThat(ask(worker, conversation, "barn.get " + id, 201).at("/data/id").asText()).isEqualTo(id.toString());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership);
        ask(worker, conversation, "barn.get " + id, 403);
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE id=?", membership);
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", worker.user());
        ask(worker, conversation, "barn.get " + id, 401);
        jdbc.update("UPDATE users SET enabled=true,platform_role='SUPER_ADMIN' WHERE id=?", worker.user());
        ask(worker, conversation, "barn.get " + id, 403);
    }
}
