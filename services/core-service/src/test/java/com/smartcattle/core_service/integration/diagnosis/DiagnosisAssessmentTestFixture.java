package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.integration.ai.VisionAssessment;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Test-owned HTTP/SQL fixtures; external image and model ports only are doubled. */
abstract class DiagnosisAssessmentTestFixture {
    static final byte[] PNG = {(byte)0x89,80,78,71,13,10,26,10,1};
    static final VisionAssessment WARNING = new VisionAssessment(VisionAssessment.Status.NEEDS_REVIEW,
        List.of(VisionAssessment.Reason.LOW_CONFIDENCE), "fixture-v1", 80.0,
        new VisionAssessment.QualityMetrics(224, 50, 128));
    static final VisionResult RESULT = new VisionResult(VisionResult.Label.HEALTHY, 79.99, "fixture-model",
        "HEALTHY", "Preliminary image label", true, 10, "Not a clinical diagnosis", WARNING);
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean VisionClient vision;
    @MockitoBean DiagnosisImageStorage storage;
    record Actor(UUID user, UUID farm, String bearer) {}
    Actor actor;
    UUID cow;

    @BeforeEach void fixtures() throws Exception {
        jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb,entitlement_policy_revision=entitlement_policy_revision+1 WHERE is_default",
            "{\"schemaVersion\":2,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\"],\"limits\":{\"activeCattle\":50,\"workerSeats\":10,\"aiAgentMonthly\":31,\"aiVisionMonthly\":10}}");
        actor = owner();
        cow = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')", cow, actor.farm(), "uc10-"+cow);
            jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) VALUES (?,?,?,'Purchased','2026-01-01',1000,200,'HEALTHY',?)",
                UUID.randomUUID(), actor.farm(), cow, actor.user());
        });
        when(vision.diagnose(any(), anyString())).thenReturn(RESULT);
        when(storage.putTemporary(anyString(), any(), anyString())).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new DiagnosisImageStorage.StoredImage(i.getArgument(0), "image/png", PNG.length);
        });
    }
    Actor owner() throws Exception {
        String name = "uc10_"+UUID.randomUUID().toString().replace("-", "");
        var data = call(post("/test/farms").with(r -> {r.setRemoteAddr(name); return r;}),
            Map.of("username",name,"email",name+"@example.test","password","StrongPass!123","farmName",name),201).path("data");
        return new Actor(UUID.fromString(data.at("/user/id").asString()),
            UUID.fromString(data.at("/user/memberships/0/farmId").asString()),"Bearer "+data.path("token").asString());
    }
    JsonNode preview(String key) throws Exception {
        return call(as(multipart("/diagnoses/preview").file(new MockMultipartFile("image","skin.png","image/png",PNG))
            .param("cattleId",cow.toString()).header("Idempotency-Key",key),actor),null,201).path("data");
    }
    JsonNode save(UUID id) throws Exception { return call(as(post("/diagnoses/{id}/save",id),actor),null,200).path("data"); }
    JsonNode call(AbstractMockHttpServletRequestBuilder<?> request,Object body,int expected) throws Exception {
        if(body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
    <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B request,Actor selected) {
        return request.header("Authorization",selected.bearer()).header("X-Farm-Id",selected.farm())
            .with(r -> {r.setRemoteAddr("uc10-"+UUID.randomUUID()); return r;});
    }
    String key() { return YearMonth.now(ZoneOffset.UTC)+":"+UUID.randomUUID(); }
}
