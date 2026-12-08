package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentConversationDiscoveryIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired EntityManager entities;
    @MockitoBean SubscriptionFeatureGuard features;
    @MockitoBean AiUsageService usage;
    @MockitoBean AgentIntentPlanner planner;

    @Test void listsOnlyOwnFarmSummariesWithStableUpdatedAtAndIdOrdering() throws Exception {
        Actor owner = actor("FARM_OWNER"), colleague = actor("FIELD_WORKER");
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), owner.farm(), colleague.user());
        Actor otherFarm = additional(owner, "ACTIVE", "ACTIVE");
        UUID low = UUID.fromString("10000000-0000-0000-0000-000000000001");
        UUID high = UUID.fromString("f0000000-0000-0000-0000-000000000002");
        UUID newest = UUID.fromString("20000000-0000-0000-0000-000000000003");
        conversation(owner.farm(), owner.user(), low, "2000-01-01Z");
        conversation(owner.farm(), owner.user(), high, "2000-01-01Z");
        conversation(owner.farm(), owner.user(), newest, "2000-01-02Z");
        conversation(owner.farm(), colleague.user(), UUID.randomUUID(), "2000-01-03Z");
        conversation(otherFarm.farm(), owner.user(), UUID.randomUUID(), "2000-01-04Z");
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,tool_result,source_refs)
                VALUES (?,?,?,'ASSISTANT','private-prompt-and-reply','{"secret":"private-tool-data"}'::jsonb,
                        '[{"resourceType":"CATTLE","resourceId":"00000000-0000-0000-0000-000000000001"}]'::jsonb)
                """, UUID.randomUUID(), high, owner.farm());
        JsonNode first = data(list(owner, "?size=1").andExpect(status().isOk()));
        JsonNode second = data(list(owner, "?page=1&size=1").andExpect(status().isOk()));
        JsonNode third = data(list(owner, "?page=2&size=1").andExpect(status().isOk()));
        assertThat(first.at("/items/0/id").asString()).isEqualTo(newest.toString());
        assertThat(second.at("/items/0/id").asString()).isEqualTo(high.toString());
        assertThat(third.at("/items/0/id").asString()).isEqualTo(low.toString());
        assertThat(first.at("/page/totalElements").asLong()).isEqualTo(3);
        assertThat(first.at("/page/totalPages").asLong()).isEqualTo(3);
        assertThat(second.at("/page/page").asInt()).isEqualTo(1);
        assertThat(second.at("/items/0").propertyNames()).containsExactlyInAnyOrder("id", "farmId", "createdAt", "updatedAt", "title");
        assertThat(second.at("/items/0/title").asString()).isEqualTo("Conversation");
        assertThat(second.toString()).doesNotContain("private-", "content", "messages", "sources", "preview", "createdBy");
        assertThat(data(list(owner, "?page=3&size=1").andExpect(status().isOk())).path("items").size()).isZero();
        JsonNode colleaguePage = data(mvc.perform(get("/agent/conversations").header("Authorization", colleague.bearer())
                .header("X-Farm-Id", owner.farm())).andExpect(status().isOk()));
        assertThat(colleaguePage.at("/page/totalElements").asLong()).isEqualTo(1);
        assertThat(colleaguePage.toString()).doesNotContain(high.toString(), low.toString(), newest.toString());
    }

    @Test void readSurvivesCommercialDenialWithoutInferenceQuotaOrMutation() throws Exception {
        Actor owner = actor("FARM_OWNER"), account = actor("FIELD_WORKER");
        UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                membership, owner.farm(), account.user());
        Actor worker = new Actor(account.user(), owner.farm(), membership, account.bearer());
        UUID id = UUID.randomUUID();
        conversation(worker.farm(), worker.user(), id, "2000-01-01Z");
        doThrow(new AppException(ErrorCode.FEATURE_NOT_INCLUDED)).when(features).requireCapability(any(), eq(Capability.AI_AGENT));
        doThrow(new AssertionError("Read must not reserve AI quota")).when(usage).admit(any());
        doThrow(new AssertionError("Read must not invoke planner")).when(planner).plan(any(String.class));
        var before = jdbc.queryForMap("SELECT * FROM agent_conversations WHERE id=?", id);
        assertThat(data(list(worker, "").andExpect(status().isOk())).at("/items/0/id").asString()).isEqualTo(id.toString());
        mvc.perform(get("/agent/conversations/" + id).header("Authorization", worker.bearer())
                .header("X-Farm-Id", worker.farm())).andExpect(status().isOk());
        mvc.perform(post("/agent/conversations").header("Authorization", worker.bearer())
                .header("X-Farm-Id", worker.farm())).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        assertThat(jdbc.queryForMap("SELECT * FROM agent_conversations WHERE id=?", id)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, id)).isZero();
    }

    @Test void listDoesNotBypassExistingHistorySourceAuthorization() throws Exception {
        Actor owner = actor("FARM_OWNER");
        UUID id = UUID.randomUUID();
        conversation(owner.farm(), owner.user(), id, "2000-01-01Z");
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,reply_kind,tool_result)
                VALUES (?,?,?,'ASSISTANT','protected snapshot','ADVICE','{"invalid":"private-source-data"}'::jsonb)
                """, UUID.randomUUID(), id, owner.farm());
        list(owner, "").andExpect(status().isOk());
        mvc.perform(get("/agent/conversations/" + id).header("Authorization", owner.bearer())
                .header("X-Farm-Id", owner.farm())).andExpect(status().isForbidden());
    }

    @Test void enforcesSelectedFarmAndCurrentMembershipIncludingSuspendedAndRevoked() throws Exception {
        Actor owner = actor("FARM_OWNER"), stranger = actor("FARM_OWNER");
        mvc.perform(get("/agent/conversations")).andExpect(status().isUnauthorized());
        mvc.perform(get("/agent/conversations").header("Authorization", owner.bearer())).andExpect(status().isBadRequest());
        mvc.perform(get("/agent/conversations").header("Authorization", owner.bearer()).header("X-Farm-Id", stranger.farm()))
                .andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", owner.membership());
        entities.clear();
        list(owner, "").andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE id=?", owner.membership());
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", owner.farm());
        entities.clear();
        list(owner, "").andExpect(status().isForbidden());
    }

    @Test void validatesPageBoundsAndReturnsStandardEmptyPage() throws Exception {
        Actor owner = actor("FARM_OWNER");
        for (String query : List.of("?page=-1", "?size=0", "?size=51", "?page=invalid", "?size=invalid")) {
            list(owner, query).andExpect(status().isBadRequest());
        }
        JsonNode empty = data(list(owner, "").andExpect(status().isOk()));
        assertThat(empty.path("items").size()).isZero();
        assertThat(empty.at("/page/page").asInt()).isZero();
        assertThat(empty.at("/page/size").asInt()).isEqualTo(20);
        assertThat(empty.at("/page/totalElements").asLong()).isZero();
        assertThat(empty.at("/page/totalPages").asLong()).isZero();
    }

    private void conversation(UUID farm, UUID creator, UUID id, String updatedAt) {
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by,created_at,updated_at) VALUES (?,?,?,'2000-01-01Z',?::timestamptz)",
                id, farm, creator, updatedAt);
    }
    private ResultActions list(Actor actor, String query) throws Exception {
        return mvc.perform(get("/agent/conversations" + query).header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()));
    }
}
