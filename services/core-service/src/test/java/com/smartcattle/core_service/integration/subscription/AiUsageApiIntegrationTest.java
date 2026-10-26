package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real admission/SQL and HTTP security; no external inference for a pending retry. */
class AiUsageApiIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String ORIGIN = "http://localhost:5173";
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1};
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired AiUsageService usage;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager transactions;
    @MockitoSpyBean EntitlementUsageRepository capacities;

    @Test void pendingMessageReturnsOnlyItsOperationAndDeadlineWithRetryAfter() throws Exception {
        assertPendingAgent("messages", AiOperationKind.AGENT_MESSAGE, false);
    }

    @Test void dispatchedDraftRetryUsesTheSamePendingResponseWithoutAnotherPlannerCall() throws Exception {
        assertPendingAgent("action-drafts", AiOperationKind.AGENT_DRAFT, true);
    }

    @Test void pendingVisionRetryReturnsMetadataWithoutDispatchingOrUploading() throws Exception {
        UUID cattle = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')",
                    cattle, actor.farm(), "pending-" + cattle);
            jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) "
                    + "VALUES (?,?,?,'Purchased','2026-01-01',1000,200,'HEALTHY',?)", UUID.randomUUID(), actor.farm(), cattle, actor.user());
        });
        String key = key();
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(PNG));
        Accepted admission = reserve(AiOperationKind.VISION_PREVIEW, cattle, key,
                AiRequestFingerprint.vision(cattle, digest, "image/png", "lesion"), false);
        var request = multipart("/diagnoses/preview").file(new MockMultipartFile("image", "skin.png", "image/png", PNG))
                .file(new MockMultipartFile("note", "", "text/plain", "lesion".getBytes(StandardCharsets.UTF_8)))
                .param("cattleId", cattle.toString()).header("Idempotency-Key", key)
                .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()).header("Origin", ORIGIN);
        pending(mvc.perform(request).andExpect(status().isConflict()).andReturn(), admission);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_previews WHERE farm_id=?", Long.class, actor.farm())).isZero();
    }

    @Test void unauthorizedRetryDoesNotDisclosePendingMetadata() throws Exception {
        String key = key();
        reserve(AiOperationKind.AGENT_MESSAGE, conversation, key,
                AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversation, "pending request"), false);
        var request = post("/agent/conversations/{id}/messages", conversation).header("X-Farm-Id", actor.farm())
                .header("Idempotency-Key", key).contentType("application/json").content("{\"content\":\"pending request\"}");
        MvcResult result = mvc.perform(request).andExpect(status().isUnauthorized()).andReturn();
        assertThat(json.readTree(result.getResponse().getContentAsString()).path("data").isNull()).isTrue();
        assertThat(result.getResponse().getHeader("Retry-After")).isNull();
    }

    @Test void disabledMembershipCannotReadPendingMetadata() throws Exception {
        String key = key();
        reserve(AiOperationKind.AGENT_MESSAGE, conversation, key,
                AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversation, "pending request"), false);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        JsonNode response = message(key, "pending request", 403);
        assertThat(response.path("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(response.path("data").isNull()).isTrue();
    }

    @Test void preflightAcceptsRetryIdentityAndExposesRetryAfter() throws Exception {
        for (String route : new String[]{"/agent/conversations/" + conversation + "/messages",
                "/agent/conversations/" + conversation + "/action-drafts", "/diagnoses/preview"}) {
            var result = mvc.perform(options(route).header("Origin", ORIGIN)
                    .header("Access-Control-Request-Method", "POST")
                    .header("Access-Control-Request-Headers", "authorization,content-type,x-farm-id,idempotency-key"))
                    .andExpect(status().isOk()).andReturn().getResponse();
            assertThat(result.getHeader("Access-Control-Allow-Headers").toLowerCase())
                    .contains("authorization", "content-type", "x-farm-id", "idempotency-key");
            assertThat(result.getHeader("Access-Control-Expose-Headers")).containsIgnoringCase("Retry-After");
        }
    }

    @Test void disallowedOriginCannotObtainPendingData() throws Exception {
        mvc.perform(options("/diagnoses/preview").header("Origin", "https://not-allowed.invalid")
                .header("Access-Control-Request-Method", "POST").header("Access-Control-Request-Headers", "idempotency-key"))
                .andExpect(status().isForbidden());
    }

    @Test void aggregateUsesServerUtcMonthAndAbsentBucketsMeanZeroNotUnconfigured() throws Exception {
        JsonNode data = entitlements(actor, 200).path("data");
        assertThat(data.has("effective")).isTrue();
        assertThat(data.has("usage")).isTrue();
        assertThat(data.path("mode").asString()).isEqualTo("ENFORCE");
        JsonNode usage = data.path("aiUsage");
        assertThat(usage.isObject()).isTrue();
        Instant start = YearMonth.now(ZoneOffset.UTC).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        assertThat(Instant.parse(usage.at("/period/start").asString())).isEqualTo(start);
        assertThat(Instant.parse(usage.at("/period/end").asString())).isEqualTo(start.atOffset(ZoneOffset.UTC).plusMonths(1).toInstant());
        assertThat(usage.path("meters").size()).isEqualTo(2);
        assertMeter(usage.path("meters").get(0), "AGENT", "EXPLICIT", 31, 0, 0, 31);
        assertMeter(usage.path("meters").get(1), "VISION", "EXPLICIT", 7, 0, 0, 7);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_usage_buckets WHERE farm_id=?", Long.class, actor.farm())).isZero();
    }

    @Test void aggregateSeparatesUsedFromReservedAndOmitsIdentitiesAndContent() throws Exception {
        message(key(), "completed private prompt", 201);
        reserve(AiOperationKind.AGENT_DRAFT, conversation, key(),
                AiRequestFingerprint.agent(AiOperationKind.AGENT_DRAFT, conversation, "pending private prompt"), false);
        JsonNode usage = entitlements(actor, 200).at("/data/aiUsage");
        assertThat(usage.size()).isEqualTo(2);
        assertMeter(usage.path("meters").get(0), "AGENT", "EXPLICIT", 31, 1, 1, 29);
        assertThat(usage.toString()).doesNotContain("prompt", "actor", "requestKey", "fingerprint", actor.user().toString());
    }

    @Test void unconfiguredMonthlyPolicyIsNotImplicitUnlimitedOrZeroQuota() throws Exception {
        jdbc.update("UPDATE service_plans SET entitlement_policy=NULL,entitlement_policy_revision=0 WHERE is_default");
        JsonNode usage = entitlements(actor, 200).at("/data/aiUsage");
        assertThat(usage.path("meters").size()).isEqualTo(2);
        for (JsonNode meter : usage.path("meters")) {
            assertThat(meter.path("state").asString()).isEqualTo("UNCONFIGURED");
            assertThat(meter.path("limit").isNull()).isTrue();
            assertThat(meter.path("remaining").isNull()).isTrue();
            assertThat(meter.path("used").asLong()).isZero();
            assertThat(meter.path("reserved").asLong()).isZero();
        }
    }

    @Test void actorCanPollOnlyTheirOwnOperationWithoutPromptOrFence() throws Exception {
        String key = key();
        Accepted admission = reserve(AiOperationKind.AGENT_MESSAGE, conversation, key,
                AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversation, "private prompt"), true);
        JsonNode data = operation(actor, actor.farm(), admission.handle().operationId(), 200).path("data");
        assertThat(data.path("id").asString()).isEqualTo(admission.handle().operationId().toString());
        assertThat(data.path("kind").asString()).isEqualTo("AGENT_MESSAGE");
        assertThat(data.path("state").asString()).isEqualTo("DISPATCHED");
        assertThat(data.path("result").isNull()).isTrue();
        assertThat(data.toString()).doesNotContain("prompt", "fingerprint", "requestKey", "fence", "actor", "safeDraftMessage");
        assertThat(counter("reserved")).isEqualTo(1);
        verifyNoInteractions(planner, drafts);
    }

    @Test void sameFarmOwnerCannotPollWorkersOperationButBothCanReadAggregate() throws Exception {
        Actor owner = actor;
        Actor account = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farm(), account.user());
        actor = new Actor(account.user(), owner.farm(), account.bearer());
        conversation = UUID.fromString(call(as(post("/agent/conversations"), actor), null, 201).at("/data/id").asString());
        String key = key();
        Accepted admission = reserve(AiOperationKind.AGENT_MESSAGE, conversation, key,
                AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversation, "worker private"), false);
        JsonNode hidden = operation(owner, owner.farm(), admission.handle().operationId(), 404);
        assertThat(hidden.path("data").isNull()).isTrue();
        operation(actor, owner.farm(), admission.handle().operationId(), 200);
        assertThat(entitlements(owner, 200).at("/data/aiUsage")).isEqualTo(entitlements(actor, 200).at("/data/aiUsage"));
    }

    @Test void foreignFarmAndMismatchedHeaderDoNotRevealOperation() throws Exception {
        String key = key();
        Accepted admission = reserve(AiOperationKind.AGENT_MESSAGE, conversation, key,
                AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversation, "private"), false);
        Actor other = owner();
        operation(other, actor.farm(), admission.handle().operationId(), 400); // header/route mismatch first
        Actor foreignSelected = new Actor(other.user(), actor.farm(), other.bearer());
        assertThat(operation(foreignSelected, actor.farm(), admission.handle().operationId(), 403).path("data").isNull()).isTrue();
        operation(actor, actor.farm(), UUID.randomUUID(), 404);
    }

    @Test void disabledAccountCannotPollEvenWithAnUnexpiredJwt() throws Exception {
        String key = key();
        Accepted admission = reserve(AiOperationKind.AGENT_MESSAGE, conversation, key,
                AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversation, "private"), false);
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", actor.user());
        operation(actor, actor.farm(), admission.handle().operationId(), 401);
        entitlements(actor, 401);
    }

    @Test void successfulDraftStatusContainsReferencesButNoGeneratedMessage() throws Exception {
        String key = key();
        draft(key, "Draft without details", 201);
        UUID id = jdbc.queryForObject("SELECT id FROM farm_ai_operations WHERE farm_id=? AND actor_id=? AND request_key=?",
                UUID.class, actor.farm(), actor.user(), key);
        JsonNode data = operation(actor, actor.farm(), id, 200).path("data");
        assertThat(data.path("state").asString()).isEqualTo("SUCCEEDED");
        assertThat(data.at("/result/kind").asString()).isEqualTo("AGENT_DRAFT");
        assertThat(data.at("/result/resourceId").asString()).isEqualTo(jdbc.queryForObject(
                "SELECT result_id FROM farm_ai_operations WHERE id=?", UUID.class, id).toString());
        assertThat(data.at("/result/draftKind").asString()).isEqualTo("CLARIFICATION");
        assertThat(data.path("result").has("safeDraftMessage")).isFalse();
        assertThat(data.path("result").size()).isEqualTo(4);
        policy(0, false);
        operation(actor, actor.farm(), id, 200); // historical reference remains available after downgrade
    }

    @Test void missingSuccessfulResourceReturnsExpiredNotAnotherInference() throws Exception {
        String key = key();
        message(key, "original request", 201);
        UUID id = jdbc.queryForObject("SELECT id FROM farm_ai_operations WHERE farm_id=? AND actor_id=? AND request_key=?",
                UUID.class, actor.farm(), actor.user(), key);
        jdbc.update("DELETE FROM agent_messages WHERE conversation_id=?", conversation);
        assertThat(operation(actor, actor.farm(), id, 409).path("code").asString()).isEqualTo("AI_REQUEST_EXPIRED");
        assertThat(counter("used")).isEqualTo(1);
    }

    @Test void abandonedStatusPreservesAccountingTruthWithoutResultOrRetryPermission() throws Exception {
        String key = key();
        Accepted admission = reserve(AiOperationKind.AGENT_MESSAGE, conversation, key,
                AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversation, "private"), true);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("UPDATE farm_ai_operations SET state='ABANDONED',completed_at=deadline,error_code='AI_REQUEST_EXPIRED' WHERE id=?",
                    admission.handle().operationId());
            jdbc.update("UPDATE farm_ai_usage_buckets SET reserved=0 WHERE farm_id=? AND meter='AGENT'", actor.farm());
        });
        JsonNode data = operation(actor, actor.farm(), admission.handle().operationId(), 200).path("data");
        assertThat(data.path("state").asString()).isEqualTo("ABANDONED");
        assertThat(data.path("errorCode").asString()).isEqualTo("AI_REQUEST_EXPIRED");
        assertThat(data.path("result").isNull()).isTrue();
        assertThat(counter("reserved")).isZero();
        verifyNoInteractions(planner, drafts);
    }

    @Test void quotaAndCountersShareEntitlementRepeatableReadSnapshot() throws Exception {
        reserve(AiOperationKind.AGENT_MESSAGE, conversation, key(),
                AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversation, "first"), false);
        AtomicBoolean updated = new AtomicBoolean();
        doAnswer(invocation -> {
            Object original = invocation.callRealMethod();
            if (updated.compareAndSet(false, true)) {
                TransactionTemplate independent = new TransactionTemplate(transactions);
                independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                independent.executeWithoutResult(tx -> policy(5, true));
                usage.admit(new AiRequest(actor.farm(), actor.user(), AiOperationKind.AGENT_MESSAGE, conversation, key(),
                        AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversation, "second")));
            }
            return original;
        }).when(capacities).count(eq(actor.farm()), any(Instant.class));
        JsonNode old = entitlements(actor, 200).at("/data/aiUsage/meters/0");
        assertThat(old.path("limit").asLong()).isEqualTo(31);
        assertThat(old.path("reserved").asLong()).isEqualTo(1);
        assertThat(old.path("remaining").asLong()).isEqualTo(30);
        JsonNode current = entitlements(actor, 200).at("/data/aiUsage/meters/0");
        assertThat(current.path("limit").asLong()).isEqualTo(5);
        assertThat(current.path("reserved").asLong()).isEqualTo(2);
        assertThat(current.path("remaining").asLong()).isEqualTo(3);
    }

    @Test void finiteSchemaOnePaidCoverageDoesNotInventMonthlyLimits() throws Exception {
        UUID plan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        Instant start = Instant.now().minusSeconds(3600);
        Instant end = Instant.now().plusSeconds(86400);
        jdbc.update("INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_snapshot,policy_revision,policy_origin) "
                + "VALUES (?,?,?,?,?,?::jsonb,1,'EXPLICIT')", UUID.randomUUID(), actor.farm(), plan, Timestamp.from(start), Timestamp.from(end),
                "{\"schemaVersion\":1,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\"],\"limits\":{\"activeCattle\":100,\"workerSeats\":10}}");
        Timestamp stored = jdbc.queryForObject("SELECT expires_at FROM farm_entitlement_terms WHERE farm_id=?", Timestamp.class, actor.farm());
        JsonNode usage = entitlements(actor, 200).at("/data/aiUsage");
        assertThat(usage.path("meters").size()).isEqualTo(2);
        for (JsonNode meter : usage.path("meters")) {
            assertThat(meter.path("state").asString()).isEqualTo("LEGACY_UNMETERED");
            assertThat(meter.path("limit").isNull()).isTrue();
            assertThat(meter.path("remaining").isNull()).isTrue();
            assertThat(Instant.parse(meter.path("purchasedCoverageEnd").asString())).isEqualTo(stored.toInstant());
        }
    }

    private JsonNode entitlements(Actor selected, int expected) throws Exception {
        return call(as(get("/farms/{farm}/subscription/entitlements", selected.farm()), selected), null, expected);
    }

    private JsonNode operation(Actor selected, UUID farm, UUID id, int expected) throws Exception {
        return call(as(get("/farms/{farm}/ai-requests/{id}", farm, id), selected), null, expected);
    }

    private void assertMeter(JsonNode actual, String meter, String state, long limit, long used, long reserved, long remaining) {
        assertThat(actual.size()).isEqualTo(7);
        assertThat(actual.path("meter").asString()).isEqualTo(meter);
        assertThat(actual.path("state").asString()).isEqualTo(state);
        assertThat(actual.path("limit").asLong()).isEqualTo(limit);
        assertThat(actual.path("used").asLong()).isEqualTo(used);
        assertThat(actual.path("reserved").asLong()).isEqualTo(reserved);
        assertThat(actual.path("remaining").asLong()).isEqualTo(remaining);
        assertThat(actual.path("purchasedCoverageEnd").isNull()).isTrue();
    }

    private void assertPendingAgent(String route, AiOperationKind kind, boolean dispatch) throws Exception {
        String key = key();
        Accepted admission = reserve(kind, conversation, key, AiRequestFingerprint.agent(kind, conversation, "pending request"), dispatch);
        MockHttpServletRequestBuilder request = as(post("/agent/conversations/{id}/" + route, conversation), actor)
                .header("Idempotency-Key", key).header("Origin", ORIGIN).contentType("application/json")
                .content(json.writeValueAsString(Map.of("content", "pending request")));
        pending(mvc.perform(request).andExpect(status().isConflict()).andReturn(), admission);
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(messages()).isZero();
        verifyNoInteractions(planner, drafts);
    }

    private Accepted reserve(AiOperationKind kind, UUID target, String key, String fingerprint, boolean dispatch) {
        var user = users.findById(actor.user()).orElseThrow();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        try {
            Accepted admission = (Accepted) usage.admit(new AiRequest(actor.farm(), actor.user(), kind, target, key, fingerprint));
            if (dispatch) assertThat(usage.dispatch(admission.handle())).isTrue();
            return admission;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void pending(MvcResult result, Accepted admission) throws Exception {
        var response = result.getResponse();
        JsonNode body = json.readTree(response.getContentAsString());
        assertThat(body.path("success").asBoolean()).isFalse();
        assertThat(body.path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
        assertThat(body.path("data").size()).isEqualTo(2);
        assertThat(body.at("/data/operationId").asString()).isEqualTo(admission.handle().operationId().toString());
        assertThat(Instant.parse(body.at("/data/deadline").asString())).isEqualTo(admission.handle().deadline());
        assertThat(response.getHeader("Retry-After")).isEqualTo("5");
        assertThat(response.getHeader("Access-Control-Expose-Headers")).containsIgnoringCase("Retry-After");
    }
}
