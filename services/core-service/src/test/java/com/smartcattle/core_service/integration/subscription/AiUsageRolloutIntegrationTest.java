package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionResult;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Same real HTTP/SQL/Redis boundary exercised in all three startup modes. Numbers are synthetic. */
class AiUsageRolloutIntegrationTest extends AiUsageRolloutSupport {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
}

@SpringBootTest(properties = {"app.subscription.entitlements.mode=OFF", "APP_AGENT_ACTIONS_ENABLED=true"})
class AiUsageRolloutOffIntegrationTest extends AiUsageRolloutSupport {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
}

@SpringBootTest(properties = {"app.subscription.entitlements.mode=OBSERVE", "APP_AGENT_ACTIONS_ENABLED=true"})
class AiUsageRolloutObserveIntegrationTest extends AiUsageRolloutSupport {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
}

abstract class AiUsageRolloutSupport extends AiMeteredAgentHttpTestDatabase {
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1};
    @MockitoBean VisionClient vision;
    @MockitoBean DiagnosisImageStorage storage;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SubscriptionPolicyProperties mode;
    @Autowired MeterRegistry metrics;
    UUID cattle;

    @BeforeEach void visionFixture() {
        cattle = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')",
                    cattle, actor.farm(), "rollout-" + cattle);
            jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) "
                    + "VALUES (?,?,?,'Purchased','2026-01-01',1000,200,'HEALTHY',?)", UUID.randomUUID(), actor.farm(), cattle, actor.user());
        });
        when(vision.diagnose(any(), anyString())).thenReturn(new VisionResult(VisionResult.Label.HEALTHY,
                99.1, "test-only", "HEALTHY", "Preliminary label", true, 8.2, "Not a clinical diagnosis"));
        when(storage.putTemporary(anyString(), any(), anyString())).thenAnswer(call ->
                new DiagnosisImageStorage.StoredImage(call.getArgument(0), "image/png", PNG.length));
    }

    @Test void everyModeRequiresDurableRetryIdentityOnAllInferenceRoutes() throws Exception {
        for (String invalid : new String[]{null, "not-an-inference-key"}) {
            message(invalid, "advice", 400);
            draft(invalid, "care", 400);
            preview(invalid, 400);
        }
        assertThat(operations()).isZero();
        verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void everyModeCommitsAndReplaysOneUnitPerLogicalOperation() throws Exception {
        String messageKey = key(), draftKey = key(), visionKey = key();
        JsonNode reply = message(messageKey, "advice", 201);
        JsonNode suggestion = draft(draftKey, "care", 201);
        JsonNode image = preview(visionKey, 201);
        assertThat(message(messageKey, "advice", 201)).isEqualTo(reply);
        assertThat(draft(draftKey, "care", 201)).isEqualTo(suggestion);
        assertThat(preview(visionKey, 201)).isEqualTo(image);
        assertThat(operations()).isEqualTo(3);
        assertThat(counter("used")).isEqualTo(2);
        assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT used FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'", Long.class, actor.farm())).isEqualTo(1);
        verify(planner, times(1)).plan(anyString(), any());
        verify(drafts, times(1)).plan(anyString());
        verify(vision, times(1)).diagnose(any(), anyString());
        verify(storage, times(1)).putTemporary(anyString(), any(), anyString());
    }

    @Test void unavailableLedgerBlocksAllExternalWorkInEveryMode() throws Exception {
        jdbc.execute("CREATE FUNCTION owned_rollout_failure() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.farm_id='" + actor.farm() + "'::uuid THEN RAISE EXCEPTION 'synthetic ledger failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER owned_rollout_failure BEFORE INSERT ON farm_ai_usage_buckets FOR EACH ROW EXECUTE FUNCTION owned_rollout_failure()");
        try {
            assertThat(message(key(), "advice", 503).path("code").asText()).isEqualTo("SERVICE_UNAVAILABLE");
            assertThat(draft(key(), "care", 503).path("code").asText()).isEqualTo("SERVICE_UNAVAILABLE");
            assertThat(preview(key(), 503).path("code").asText()).isEqualTo("SERVICE_UNAVAILABLE");
        } finally {
            jdbc.execute("DROP TRIGGER owned_rollout_failure ON farm_ai_usage_buckets");
            jdbc.execute("DROP FUNCTION owned_rollout_failure()");
        }
        assertThat(operations()).isZero();
        verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void onlyEnforceNumericallyDeniesWhileObserveRecordsProjectedDenials() throws Exception {
        jdbc.update("UPDATE service_plans SET entitlement_policy=jsonb_set(jsonb_set(entitlement_policy,'{limits,aiAgentMonthly}','0'),'{limits,aiVisionMonthly}','0') WHERE is_default");
        double before = denials();
        boolean enforced = mode.mode().name().equals("ENFORCE");
        int expected = enforced ? 409 : 201;
        message(key(), "advice", expected);
        draft(key(), "care", expected);
        preview(key(), expected);
        assertThat(operations()).isEqualTo(enforced ? 0 : 3);
        assertThat(counter("used")).isEqualTo(enforced ? 0 : 2);
        assertThat(denials() - before).isEqualTo(mode.mode().name().equals("OBSERVE") ? 3 : 0);
        if (enforced) verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void finitePurchasedSchemaOneRightsSurviveActivationWithoutInventedLimits() throws Exception {
        UUID plan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        String snapshot = "{\"schemaVersion\":1,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\"],\"limits\":{\"activeCattle\":100,\"workerSeats\":10}}";
        jdbc.update("INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_snapshot,policy_revision,policy_origin) "
                + "VALUES (?,?,?,?,?,?::jsonb,1,'EXPLICIT')", UUID.randomUUID(), actor.farm(), plan,
                Timestamp.from(Instant.now().minusSeconds(3600)), Timestamp.from(Instant.now().plusSeconds(86400)), snapshot);
        message(key(), "advice", 201);
        draft(key(), "care", 201);
        preview(key(), 201);
        JsonNode usage = call(as(get("/farms/{id}/subscription/entitlements", actor.farm()), actor), null, 200).at("/data/aiUsage");
        for (JsonNode meter : usage.path("meters")) {
            assertThat(meter.path("state").asText()).isEqualTo("LEGACY_UNMETERED");
            assertThat(meter.path("limit").isNull()).isTrue();
            assertThat(meter.path("purchasedCoverageEnd").isTextual()).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT policy_snapshot->>'schemaVersion' FROM farm_entitlement_terms WHERE farm_id=?", String.class, actor.farm())).isEqualTo("1");
    }

    private JsonNode preview(String key, int expected) throws Exception {
        var request = multipart("/diagnoses/preview").file(new MockMultipartFile("image", "skin.png", "image/png", PNG))
                .param("cattleId", cattle.toString()).header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                .with(servlet -> { servlet.setRemoteAddr("rollout-" + UUID.randomUUID()); return servlet; });
        if (key != null) request.header("Idempotency-Key", key);
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
    private long operations() { return jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE farm_id=?", Long.class, actor.farm()); }
    private double denials() {
        return metrics.find("smartcattle.ai.usage.would_deny").tag("reason", "AI_USAGE_LIMIT_EXCEEDED").counters()
                .stream().mapToDouble(counter -> counter.count()).sum();
    }
}
