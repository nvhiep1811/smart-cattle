package com.smartcattle.core_service.testsupport.proposal;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.CanonicalRequest;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.View;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolProposalInput;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalAuthorization;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalService;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Test-only HTTP adapter exercises real JWT/source/tenant/service transactions before public routes exist. */
@Import(DelegatedProposalTestDatabase.Endpoints.class)
public abstract class DelegatedProposalTestDatabase extends AiMeteredAgentHttpTestDatabase {
    public record Worker(Actor actor, UUID membership, UUID conversation) { }
    protected Worker worker() throws Exception {
        Actor account = owner(); UUID member = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')", member, actor.farm(), account.user());
        Actor selected = new Actor(account.user(), actor.farm(), account.bearer());
        UUID conversation = UUID.fromString(call(as(post("/agent/conversations"), selected), null, 201).at("/data/id").asString());
        return new Worker(selected, member, conversation);
    }
    protected UUID cattle() throws Exception {
        return UUID.fromString(call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", "DP-" + UUID.randomUUID().toString().substring(0, 8), "breed", "Brahman", "sex", "FEMALE",
                        "source", "Synthetic fixture", "birthDate", LocalDate.now().minusYears(2).toString(),
                        "entryDate", LocalDate.now().minusDays(7).toString(), "purchasePrice", 9000000,
                        "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString());
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class Endpoints {
        @Bean FixtureController delegatedFixtureController(DelegatedProposalAuthorization authorization,
                DelegatedProposalService proposals, BusinessToolCatalog catalog, BusinessToolProposalInput input, JsonMapper json) {
            return new FixtureController(authorization, proposals, catalog, input, json);
        }
    }
    @TestComponent @RestController
    record FixtureController(DelegatedProposalAuthorization authorization, DelegatedProposalService proposals,
            BusinessToolCatalog catalog, BusinessToolProposalInput input, JsonMapper json) {
        @PostMapping("/test/delegated/{id}/withdraw") ApiResponse<View> withdraw(@RequestHeader("X-Farm-Id") UUID farm, @PathVariable UUID id) {
            return ApiResponse.success("SUCCESS", "Fixture withdrawal", proposals.withdraw(farm, id));
        }
        @PostMapping("/test/delegated/create") ApiResponse<View> create(@RequestHeader("X-Farm-Id") UUID farm,
                @RequestHeader("Idempotency-Key") UUID key, @RequestBody JsonNode body) {
            var requester = authorization.requireAgentRequester(farm, UUID.fromString(body.path("conversationId").asString()));
            String tool = body.path("toolName").asString();
            var definition = catalog.writeDefinitions().stream().filter(d -> d.name().equals(tool.replace(".create", ".propose_create"))).findFirst().orElseThrow();
            var envelope = json.createObjectNode().put("idempotencyKey", key.toString()).put("approvalMode", "OWNER");
            envelope.set("arguments", body.path("arguments"));
            var parsed = input.parse(definition, tool, envelope);
            return ApiResponse.success("SUCCESS", "Fixture proposal", proposals.create(requester,
                    new CanonicalRequest(parsed.key(), tool, parsed.approvalMode(), parsed.command(), parsed.fingerprint())));
        }
    }
}
