package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real HTTP/JWT/authorization/SQL, synthetic immutable financial records, no provider calls. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentHistoryIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final Instant AT = Instant.parse("2026-10-01T12:00:00Z");
    private static final UUID PLAN = UUID.fromString("00000000-0000-0000-0000-000000000001");
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    private User owner;
    private UUID farm;
    private String token;

    @BeforeEach void fixture() {
        owner = user(); farm = newFarm(owner.getId());
        token = "Bearer " + tokens.generateToken(owner);
    }

    @Test void authorizationRejectsAnonymousForeignOwnerWorkerAndRevokedMembership() throws Exception {
        mvc.perform(get(route())).andExpect(status().isUnauthorized());
        var outsider = user();
        mvc.perform(get(route()).header("Authorization", "Bearer " + tokens.generateToken(outsider)))
                .andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=?", farm);
        mvc.perform(request()).andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER',status='DISABLED' WHERE farm_id=?", farm);
        mvc.perform(request()).andExpect(status().isForbidden());
    }

    @Test void rejectsMismatchedSelectorAndFarmScopedSessionRevocation() throws Exception {
        mvc.perform(request().header("X-Farm-Id", UUID.randomUUID())).andExpect(status().isBadRequest());
        jdbc.update("UPDATE farm_memberships SET required_after_authentication_generation=? WHERE farm_id=?",
                owner.getAuthenticationGeneration(), farm);
        mvc.perform(request()).andExpect(status().isForbidden());
    }

    @Test void keepsEveryProviderEventDistinctAndUsesOnlyOrderSnapshotsAndSafeLocalReferences() throws Exception {
        UUID order = order(farm, "PURCHASE");
        UUID applied = event(order, "APPLIED", AT, 100);
        UUID rejected = event(order, "REJECTED", AT.plusSeconds(1), 80);
        UUID extra = event(order, "REQUIRES_RECONCILIATION", AT.plusSeconds(2), 100);
        jdbc.update("UPDATE service_plans SET name='Changed catalog name' WHERE id=?", PLAN);
        JsonNode data = read(request().param("size", "50"));
        assertThat(data.path("page").path("totalElements").asInt()).isEqualTo(3);
        assertThat(ids(data)).containsExactlyInAnyOrder("payment:" + applied, "payment:" + rejected, "payment:" + extra);
        for (JsonNode row : data.path("items")) {
            assertThat(row.path("kind").asText()).isEqualTo("PROVIDER_PAYMENT");
            assertThat(row.path("planName").asText()).isEqualTo("Purchased snapshot");
            assertThat(row.path("planCode").asText()).isEqualTo("SNAPSHOT");
            assertThat(row.path("operation").asText()).isEqualTo("PURCHASE");
            assertThat(row.path("reference").asText()).startsWith("payment:");
            assertThat(row.toString()).doesNotContain("INTERNAL-SECRET", "eventHash", "providerReference",
                    "rejectionReason", "transactionDateTime", "lastError", "providerRequest", "providerLink");
        }
        assertThat(read(request()).path("items")).isEqualTo(data.path("items"));
    }

    @Test void excludesUnboundAndForeignEventsEvenWithMatchingProviderCodesOrAnOwnedSecondFarm() throws Exception {
        UUID ownOrder = order(farm, "PURCHASE");
        UUID ownEvent = event(ownOrder, "VERIFIED", AT, 100);
        UUID foreignFarm = newFarm(user().getId());
        event(order(foreignFarm, "PURCHASE"), "APPLIED", AT, 999);
        UUID secondOwnedFarm = newFarm(owner.getId());
        event(order(secondOwnedFarm, "PURCHASE"), "APPLIED", AT, 555);
        UUID unbound = event(null, "UNMATCHED", AT, 777);
        jdbc.update("UPDATE subscription_payment_events SET provider_order_code=(SELECT provider_order_code FROM subscription_payment_events WHERE id=?) WHERE id=?",
                ownEvent, unbound);
        assertThat(ids(read(request()))).containsExactly("payment:" + ownEvent);
    }

    @Test void pagesDeterministicallyAcrossTiedServerTimesAndFiltersBeforeCounting() throws Exception {
        UUID order = order(farm, "RENEW");
        for (int i = 0; i < 5; i++) event(order, i == 0 ? "REJECTED" : "APPLIED", AT, 100 + i);
        JsonNode first = read(request().param("size", "2"));
        JsonNode second = read(request().param("size", "2").param("page", "1"));
        JsonNode last = read(request().param("size", "2").param("page", "2"));
        Set<String> seen = new HashSet<>(ids(first));
        assertThat(ids(second)).doesNotContainAnyElementsOf(seen); seen.addAll(ids(second));
        assertThat(ids(last)).doesNotContainAnyElementsOf(seen); seen.addAll(ids(last));
        assertThat(seen).hasSize(5);
        assertThat(first.path("page").path("totalPages").asInt()).isEqualTo(3);
        assertThat(ids(read(request().param("size", "2")))).isEqualTo(ids(first));
        JsonNode filtered = read(request().param("status", "REJECTED").param("kind", "PROVIDER_PAYMENT")
                .param("from", AT.toString()).param("to", AT.plusSeconds(1).toString()));
        assertThat(filtered.path("page").path("totalElements").asInt()).isEqualTo(1);
        assertThat(read(request().param("to", AT.toString())).path("items")).isEmpty();
        assertThat(read(request().param("from", AT.plusSeconds(1).toString())).path("items")).isEmpty();
        JsonNode beyond = read(request().param("page", "2147483647"));
        assertThat(beyond.path("items")).isEmpty();
        assertThat(beyond.path("page").path("totalElements").asInt()).isEqualTo(5);
    }

    @Test void historyDoesNotExposeAnEarlierFarmOwnersPayments() throws Exception {
        UUID history = order(farm, "PURCHASE");
        event(history, "APPLIED", AT, 100);
        User replacement = user();
        jdbc.update("UPDATE farm_memberships SET user_id=? WHERE farm_id=?", replacement.getId(), farm);
        var newestRequest = get(route()).header("Authorization", "Bearer " + tokens.generateToken(replacement));
        assertThat(ids(read(newestRequest))).isEmpty();
    }

    @Test void rejectsInvalidPagingDatesAndUnknownFilters() throws Exception {
        for (var input : new String[][]{{"page", "-1"}, {"size", "0"}, {"size", "51"}, {"size", "oops"},
                {"from", "not-an-instant"}, {"from", "2026-10-01T12:00:00"}, {"status", "PAID"}, {"kind", "CASH"}}) {
            mvc.perform(request().param(input[0], input[1])).andExpect(status().isBadRequest());
        }
        mvc.perform(request().param("from", AT.toString()).param("to", AT.toString())).andExpect(status().isBadRequest());
        mvc.perform(request().param("from", AT.plusSeconds(1).toString()).param("to", AT.toString()))
                .andExpect(status().isBadRequest());
    }

    @Test void instantBoundsPreserveSubMicrosecondExclusivityAndOffsets() throws Exception {
        UUID paid = event(order(farm, "PURCHASE"), "APPLIED", AT, 100);
        assertThat(ids(read(request().param("to", AT.plusNanos(1).toString())))).containsExactly("payment:" + paid);
        assertThat(read(request().param("from", AT.plusNanos(1).toString())).path("items")).isEmpty();
        assertThat(ids(read(request().param("from", "2026-10-01T19:00:00+07:00")))).containsExactly("payment:" + paid);
    }

    private User user() {
        String name = "history_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("fixture-only").build());
    }
    private UUID newFarm(UUID user) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'History fixture')", id);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", UUID.randomUUID(), id, user);
        return id;
    }
    private UUID order(UUID farmId, String operation) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,operation,offer,status,created_at,expires_at)
                VALUES (?,?,?,?,?,0,?, '{"code":"SNAPSHOT","name":"Purchased snapshot"}'::jsonb,'EXPIRED',?,?)
                """, id, farmId, owner.getId(), id.toString(), PLAN, operation, Timestamp.from(AT), Timestamp.from(AT.plusSeconds(900)));
        return id;
    }
    private UUID event(UUID order, String state, Instant at, long amount) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_payment_events(id,provider_channel,event_hash,provider_order_code,payment_link_id,
                    provider_reference,amount,currency,provider_code,provider_success,received_at,state,subscription_order_id,
                    rejection_reason,transaction_date_time)
                VALUES (?,'history-fixture',?,1,'INTERNAL-SECRET-LINK',?,?,'VND','00',true,?,?,?,'INTERNAL-SECRET-ERROR','untrusted provider time')
                """, id, id.toString().replace("-", "").repeat(2), "INTERNAL-SECRET-" + id, amount, Timestamp.from(at), state, order);
        return id;
    }
    private String route() { return "/farms/" + farm + "/subscription/payments"; }
    private MockHttpServletRequestBuilder request() {
        return get(route()).header("Authorization", token)
                .with(r -> { r.setRemoteAddr("history_" + farm); return r; });
    }
    private JsonNode read(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }
    private List<String> ids(JsonNode data) {
        List<String> ids = new ArrayList<>();
        data.path("items").forEach(row -> ids.add(row.path("id").asText()));
        assertThat(new LinkedHashSet<>(ids)).hasSize(ids.size());
        return ids;
    }
}
