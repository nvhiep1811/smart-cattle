package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Separate from the concurrently edited acceptance regressions; uses only existing issuance APIs. */
@SpringBootTest(properties = {
        "app.farm.existing-worker-invitations-enabled=true",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutgoingWorkerInvitationListIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired EntitlementUsageRepository usage;

    @Test
    void aLostIssuanceResponseCanBeRecoveredAndRevokedWithoutReturningTheCode() throws Exception {
        Actor source = owner(), destination = owner(), target = worker(source);
        JsonNode issued = issue(destination, Map.of("channel", "CODE", "intent", "JOIN",
                "username", accountRow(target.user()).get("username")));
        assertThat(usage.count(destination.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        JsonNode page = data(list(destination, destination.farm(), "").andExpect(status().isOk()));
        assertThat(page.at("/page/totalElements").asInt()).isEqualTo(1);
        JsonNode item = page.path("items").get(0);
        assertThat(item.path("id").asString()).isEqualTo(issued.path("id").asString());
        assertThat(item.path("channel").asString()).isEqualTo("CODE");
        assertThat(item.path("status").asString()).isEqualTo("PENDING");
        assertThat(item.path("expiresAt").asString()).isEqualTo(issued.path("expiresAt").asString());
        // An allowlist prevents accidental exposure of hashes, request receipts, recipients, or capability material.
        assertThat(fields(item)).containsExactlyInAnyOrder("id", "channel", "status", "expiresAt");
        assertThat(item.toString()).doesNotContain(issued.path("code").asString());

        mvc.perform(delete("/farms/{farm}/worker-invitations/{id}", destination.farm(), item.path("id").asString())
                        .header("Authorization", destination.bearer()).header("X-Farm-Id", destination.farm()))
                .andExpect(status().isOk());
        assertThat(usage.count(destination.farm(), Instant.now()).workerSeats()).isZero();
        JsonNode after = data(list(destination, destination.farm(), "").andExpect(status().isOk()));
        assertThat(after.at("/items/0/status").asString()).isEqualTo("REVOKED");
    }

    @Test
    void decoyAndRealEmailInvitationsHaveTheSameSafePublicShape() throws Exception {
        Actor source = owner(), destination = owner(), target = worker(source);
        JsonNode real = issue(destination, Map.of("channel", "EMAIL", "intent", "JOIN",
                "email", accountRow(target.user()).get("email")));
        JsonNode decoy = issue(destination, Map.of("channel", "EMAIL", "intent", "JOIN",
                "email", "unknown_" + UUID.randomUUID() + "@example.test"));
        JsonNode items = data(list(destination, destination.farm(), "").andExpect(status().isOk())).path("items");
        assertThat(items.size()).isEqualTo(2);
        List<String> ids = new ArrayList<>();
        for (JsonNode item : items) {
            assertThat(fields(item)).containsExactlyInAnyOrder("id", "channel", "status", "expiresAt");
            assertThat(item.path("channel").asString()).isEqualTo("EMAIL");
            assertThat(item.path("status").asString()).isEqualTo("PENDING");
            ids.add(item.path("id").asString());
        }
        assertThat(ids).containsExactlyInAnyOrder(real.path("id").asString(), decoy.path("id").asString());
    }

    @Test
    void listingIsOwnerOnlyFarmScopedAndSelectorChecked() throws Exception {
        Actor owner = owner(), other = owner(), employee = worker(owner);
        issue(other, Map.of("channel", "CODE", "intent", "JOIN", "username", "unknown_" + UUID.randomUUID()));
        JsonNode own = data(list(owner, owner.farm(), "").andExpect(status().isOk()));
        assertThat(own.path("items").size()).isZero();
        assertThat(own.at("/page/totalElements").asInt()).isZero();
        list(employee, owner.farm(), "").andExpect(status().isForbidden());
        mvc.perform(get("/farms/{farm}/worker-invitations", other.farm())
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", other.farm()))
                .andExpect(status().isForbidden());
        list(owner, other.farm(), "").andExpect(status().isBadRequest());
    }

    @Test
    void pagingIsDeterministicAndRejectsUnboundedInput() throws Exception {
        Actor owner = owner();
        JsonNode first = issue(owner, Map.of("channel", "CODE", "intent", "JOIN", "username", "unknown_" + UUID.randomUUID()));
        JsonNode second = issue(owner, Map.of("channel", "CODE", "intent", "JOIN", "username", "unknown_" + UUID.randomUUID()));
        // Invitation created_at is immutable; use persisted evidence rather than rewriting issuance history.
        List<String> expected = jdbc.query("""
                SELECT id FROM farm_membership_invitations WHERE farm_id=? ORDER BY created_at DESC,id DESC
                """, (row, number) -> row.getObject(1, UUID.class).toString(), owner.farm());
        assertThat(expected).containsExactlyInAnyOrder(first.path("id").asString(), second.path("id").asString());
        List<String> actual = new ArrayList<>();
        for (int page = 0; page < 2; page++) {
            JsonNode response = data(list(owner, owner.farm(), "?size=1&page=" + page).andExpect(status().isOk()));
            assertThat(response.at("/page/totalElements").asInt()).isEqualTo(2);
            assertThat(response.at("/page/totalPages").asInt()).isEqualTo(2);
            assertThat(response.path("items").size()).isEqualTo(1);
            actual.add(response.at("/items/0/id").asString());
        }
        assertThat(actual).containsExactlyElementsOf(expected);
        for (String query : List.of("?page=-1", "?size=0", "?size=51")) {
            list(owner, owner.farm(), query).andExpect(status().isBadRequest());
        }
    }

    private JsonNode issue(Actor actor, Map<String, ?> payload) throws Exception {
        return data(mvc.perform(post("/farms/{farm}/worker-invitations", actor.farm())
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(json.writeValueAsString(payload))).andExpect(status().isAccepted()));
    }

    private ResultActions list(Actor actor, UUID selected, String query) throws Exception {
        return mvc.perform(get("/farms/" + actor.farm() + "/worker-invitations" + query)
                .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                .header("Authorization", actor.bearer()).header("X-Farm-Id", selected));
    }

    private List<String> fields(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.properties().forEach(property -> names.add(property.getKey()));
        return names;
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).path("data");
    }
}
