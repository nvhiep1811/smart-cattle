package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Committed SQL, real JWT filters, AOP and dedicated Redis; providers never contacted. */
@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true",
        "app.ai.usage.vision-requests-per-minute=2"})
class AiActorThrottleIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @MockitoBean VisionClient vision;
    @MockitoBean DiagnosisImageStorage storage;
    @MockitoSpyBean StringRedisTemplate redisSpy;
    @Autowired PlatformTransactionManager transactions;

    @Test void switchingIpCannotBypassMessageActorWindowAndRetriesDoNotChargeAgain() throws Exception {
        String retry = key();
        for (int i = 0; i < 20; i++) message(retry, "Chăm sóc", 201);
        assertThat(message(retry, "Chăm sóc", 429).path("code").asString()).isEqualTo("TOO_MANY_REQUESTS");
        assertThat(counter("used")).isEqualTo(1);
        assertThat(messages()).isEqualTo(2);
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void draftHasItsOwnTenRequestWindowAndCannotBeResetByIp() throws Exception {
        String retry = key();
        for (int i = 0; i < 10; i++) draft(retry, "Lập lịch", 201);
        assertThat(draft(retry, "Lập lịch", 429).path("code").asString()).isEqualTo("TOO_MANY_REQUESTS");
        message(key(), "Chăm sóc", 201);
        assertThat(counter("used")).isEqualTo(2);
        verify(drafts, times(1)).plan(anyString());
    }

    @Test void twoActorsSharingAnIpHaveSeparateWindowsBelowTheExistingIpCeiling() throws Exception {
        Actor other = owner();
        UUID otherConversation = create(other);
        String sharedIp = "nat-" + UUID.randomUUID();
        String first = key(), second = key();
        for (int i = 0; i < 5; i++) {
            at(actor, conversation, sharedIp, first, 201);
            at(other, otherConversation, sharedIp, second, 201);
        }
        verify(planner, times(2)).plan(anyString(), anyList());
    }

    @Test void sharedIpCeilingIsStillAppliedAcrossDifferentActors() throws Exception {
        Actor other = owner(); UUID otherConversation = create(other);
        String sharedIp = "nat-" + UUID.randomUUID();
        String first = key(), second = key();
        for (int i = 0; i < 10; i++) {
            at(actor, conversation, sharedIp, first, 201);
            at(other, otherConversation, sharedIp, second, 201);
        }
        assertThat(at(other, otherConversation, sharedIp, second, 429).path("code").asString()).isEqualTo("TOO_MANY_REQUESTS");
        verify(planner, times(2)).plan(anyString(), anyList());
    }

    @Test void changingSelectedFarmDoesNotResetTheActorWindow() throws Exception {
        Actor farmOwner = owner();
        jdbc.update("INSERT INTO farm_memberships(id,user_id,farm_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), actor.user(), farmOwner.farm());
        Actor secondFarm = new Actor(actor.user(), farmOwner.farm(), actor.bearer());
        UUID otherConversation = create(secondFarm);
        String first = key(), second = key();
        for (int i = 0; i < 10; i++) {
            at(actor, conversation, "a-" + UUID.randomUUID(), first, 201);
            at(secondFarm, otherConversation, "b-" + UUID.randomUUID(), second, 201);
        }
        at(secondFarm, otherConversation, "c-" + UUID.randomUUID(), second, 429);
        verify(planner, times(2)).plan(anyString(), anyList());
    }

    @Test void anonymousRequestCannotSpoofAnActorHeaderOrInvokeInference() throws Exception {
        call(post("/agent/conversations/{id}/messages", conversation).header("Idempotency-Key", key())
                .header("X-Actor-Id", actor.user()).header("X-Farm-Id", actor.farm()), Map.of("content", "Chăm sóc"), 401);
        verifyNoInteractions(planner, drafts);
        assertThat(counter("used")).isZero();
    }

    @Test void visionUsesConfiguredTechnicalBudgetBeforeInvalidImageCanReachProviders() throws Exception {
        UUID cattle = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
        jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')",
                cattle, actor.farm(), "throttle-" + cattle);
        jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) "
                + "VALUES (?,?,?,'Purchased','2026-01-01',1000,200,'HEALTHY',?)", UUID.randomUUID(), actor.farm(), cattle, actor.user());
        });
        for (int i = 0; i < 3; i++) {
            var request = multipart("/diagnoses/preview").file(new MockMultipartFile("image", "bad.png", "image/png", new byte[]{1,2,3}))
                    .param("cattleId", cattle.toString()).header("Authorization", actor.bearer())
                    .header("X-Farm-Id", actor.farm()).header("Idempotency-Key", key())
                    .with(servlet -> { servlet.setRemoteAddr("vision-" + UUID.randomUUID()); return servlet; });
            var response = mvc.perform(request).andExpect(status().is(i < 2 ? 400 : 429)).andReturn().getResponse();
            assertThat(json.readTree(response.getContentAsString()).path("code").asString())
                    .isEqualTo(i < 2 ? "INVALID_INPUT" : "TOO_MANY_REQUESTS");
        }
        verifyNoInteractions(vision, storage);
    }

    @Test void redisFailureFailsClosedBeforeAdmissionAndResponseDoesNotLeakDetails() throws Exception {
        doAnswer(invocation -> {
            List<?> keys = invocation.getArgument(1);
            if (keys.getFirst().toString().startsWith("agent_conversation_message:"))
                throw new RedisConnectionFailureException("sensitive-endpoint-must-not-leak");
            return invocation.callRealMethod();
        }).when(redisSpy).execute(any(), anyList(), any(Object[].class));
        JsonNode failure = message(key(), "Chăm sóc", 503);
        assertThat(failure.path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(failure.toString()).doesNotContain("sensitive-endpoint");
        assertThat(counter("reserved")).isZero();
        verifyNoInteractions(planner, drafts);
    }

    private UUID create(Actor selected) throws Exception {
        return UUID.fromString(call(as(post("/agent/conversations"), selected), null, 201).at("/data/id").asString());
    }
    private JsonNode at(Actor selected, UUID target, String ip, String retry, int expected) throws Exception {
        MockHttpServletRequestBuilder request = as(post("/agent/conversations/{id}/messages", target), selected)
                .header("Idempotency-Key", retry).with(servlet -> { servlet.setRemoteAddr(ip); return servlet; });
        return call(request, Map.of("content", "Chăm sóc"), expected);
    }
}
