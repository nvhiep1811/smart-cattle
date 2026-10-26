package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceGenerator;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionResult;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.junit.jupiter.api.AfterAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.flyway.default-schema=entitlement_ai_modes_verify",
        "spring.jpa.properties.hibernate.default_schema=entitlement_ai_modes_verify",
        "spring.datasource.hikari.schema=entitlement_ai_modes_verify",
        "app.subscription.entitlements.mode=OFF", "APP_AGENT_ACTIONS_ENABLED=true"})
class AiEntitlementOffIntegrationTest extends AiEntitlementModeTestSupport {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Override boolean observesDenials() { return false; }
}

@SpringBootTest(properties = {"spring.flyway.default-schema=entitlement_ai_modes_verify",
        "spring.jpa.properties.hibernate.default_schema=entitlement_ai_modes_verify",
        "spring.datasource.hikari.schema=entitlement_ai_modes_verify",
        "app.subscription.entitlements.mode=OBSERVE", "APP_AGENT_ACTIONS_ENABLED=true"})
class AiEntitlementObserveIntegrationTest extends AiEntitlementModeTestSupport {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Override boolean observesDenials() { return true; }
}

@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class AiEntitlementModeTestSupport {
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry metrics;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) AgentIntentPlanner planner;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) AgentAdviceGenerator generator;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) AgentActionDraftPlanner drafts;
    @MockitoBean VisionClient vision;
    @MockitoBean DiagnosisImageStorage storage;
    abstract boolean observesDenials();

    @Test void disabledCommercialEnforcementStillPersistsAgentAndVisionResults() throws Exception {
        when(generator.generate(any())).thenThrow(new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.NO_DISPATCH));
        jdbc.update("""
                UPDATE service_plans SET entitlement_policy=
                    '{"schemaVersion":1,"capabilities":[],"limits":{"activeCattle":50,"workerSeats":10}}'::jsonb,
                    entitlement_policy_revision=1 WHERE is_default=true
                """);
        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(ReplyKind.ADVICE, "none", null, null, null, null, null, null));
        when(drafts.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS, AgentActionDraftChoice.MissingField.MULTIPLE));
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(new VisionResult(VisionResult.Label.HEALTHY,
                99.1, "test-model", "HEALTHY", "No supported skin abnormality label", true, 8.2, "Not a clinical diagnosis"));
        when(storage.putTemporary(anyString(), any(byte[].class), eq("image/png")))
                .thenAnswer(call -> new DiagnosisImageStorage.StoredImage(call.getArgument(0), "image/png", ((byte[]) call.getArgument(1)).length));
        String name = "aimode_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode account = call(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; }),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name));
        String token = account.path("token").asString(), farm = account.at("/user/memberships/0/farmId").asString();
        double agentBefore = denied("AI_AGENT"), visionBefore = meteredDenied("VISION"), meteredBefore = meteredDenied("AGENT");
        String conversation = call(as(post("/agent/conversations"), token, farm), null).path("id").asString();
        call(as(post("/agent/conversations/{id}/messages", conversation), token, farm), Map.of("content", "Chăm sóc"));
        call(as(post("/agent/conversations/{id}/action-drafts", conversation), token, farm), Map.of("content", "Chăm sóc"));
        String cattle = call(as(post("/cattle"), token, farm).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", name, "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                        "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY")).path("id").asString();
        mvc.perform(as(multipart("/diagnoses/preview").file(new MockMultipartFile("image", "skin.png", "image/png",
                        new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a})).param("cattleId", cattle), token, farm))
                .andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, UUID.fromString(farm))).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_previews WHERE farm_id=?", Long.class, UUID.fromString(farm))).isEqualTo(1);
        assertThat(denied("AI_AGENT") - agentBefore).isEqualTo(observesDenials() ? 1 : 0);
        assertThat(meteredDenied("AGENT") - meteredBefore).isEqualTo(observesDenials() ? 2 : 0);
        assertThat(meteredDenied("VISION") - visionBefore).isEqualTo(observesDenials() ? 1 : 0);
    }

    private double denied(String target) {
        var counter = metrics.find("smartcattle.subscription.would_deny").tags("reason", "FEATURE_NOT_INCLUDED", "target", target).counter();
        return counter == null ? 0 : counter.count();
    }
    private double meteredDenied(String meter) {
        var counter = metrics.find("smartcattle.ai.usage.would_deny")
                .tags("reason", "FEATURE_NOT_INCLUDED", "meter", meter).counter();
        return counter == null ? 0 : counter.count();
    }
    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B request, String token, String farm) {
        return request.header("Authorization", "Bearer " + token).header("X-Farm-Id", farm)
                .with(r -> {
                    r.setRemoteAddr("aimode-" + UUID.randomUUID());
                    if (r.getRequestURI().equals("/diagnoses/preview") || r.getRequestURI().startsWith("/agent/conversations/")
                            && (r.getRequestURI().endsWith("/messages") || r.getRequestURI().endsWith("/action-drafts"))) {
                        r.addHeader("Idempotency-Key", AgentRetryTestFixtures.key());
                    }
                    return r;
                });
    }
    private JsonNode call(AbstractMockHttpServletRequestBuilder<?> request, Object body) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
    }
}
