package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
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
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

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
    private static final String HASH = "a".repeat(64);
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired FarmSubscriptionAccess subscriptions;
    private User owner;
    private UUID farm;
    private String token;

    @BeforeEach void fixture() {
        owner = user(); farm = newFarm(owner.getId());
        token = "Bearer " + tokens.generateToken(owner);
        EntitlementTestFixtures.configure(jdbc, PLAN);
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

    @Test @Transactional
    void ownerReadsEmptyHistoryWithoutAnActiveSubscriptionOrBusinessWriteEntitlement() throws Exception {
        // Activate only this rollback-only, class-owned test schema, not any running environment.
        jdbc.update("""
                UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,
                    manifest_sha256=?,captured_farm_count=0,activated_at=CURRENT_TIMESTAMP WHERE singleton
                """, HASH);
        assertThat(subscriptions.resolve(farm, Instant.now())).isEqualTo(FarmSubscriptionAccess.State.READ_ONLY);
        mvc.perform(request().header("X-Farm-Id", farm)).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true)).andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.page.totalElements").value(0));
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

    @Test void creditOnlyUpgradeProducesJournalMovementsNotFabricatedCashAndReadsHaveNoSideEffects() throws Exception {
        UUID order = order(farm, "UPGRADE"); UUID quote = quote(order);
        jdbc.update("UPDATE subscription_orders SET upgrade_quote_id=?,payable_vnd=0,status='CREDIT_APPLIED',settlement_applied_at=? WHERE id=?",
                quote, Timestamp.from(AT), order);
        UUID term = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,source_order_id,effective_at,expires_at,policy_origin)
                VALUES (?,?,?,?,?,?,'LEGACY_COMPAT')
                """, term, farm, PLAN, order, Timestamp.from(AT), Timestamp.from(AT.plusSeconds(86400)));
        UUID conversion = credit("CONVERSION", 500, term, null, null, null);
        UUID charge = credit("CHARGE", -400, null, quote, null, null);
        UUID reversal = credit("REVERSAL", 400, null, null, charge, null);
        UUID delay = credit("DELAY", 10, null, null, null, quote);
        JsonNode result = read(request());
        assertThat(ids(result)).containsExactlyInAnyOrder("credit:" + conversion, "credit:" + charge, "credit:" + reversal, "credit:" + delay);
        assertThat(read(request().param("kind", "PROVIDER_PAYMENT")).path("items")).isEmpty();
        JsonNode charges = read(request().param("kind", "CREDIT_CHARGE").param("status", "RECORDED"));
        assertThat(charges.path("items").get(0).path("amount").asLong()).isEqualTo(-400);
        assertThat(charges.path("items").get(0).path("operation").asText()).isEqualTo("UPGRADE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Integer.class, farm)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("CREDIT_APPLIED");
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void refundApprovalIsNotMoneyMovedButRecordedRefundIsDistinctFromItsPayment() throws Exception {
        UUID order = order(farm, "UPGRADE"); UUID quote = quote(order);
        UUID paid = event(order, "VERIFIED", AT, 100);
        UUID resolution = resolution(order, quote, paid, "MANUAL_REFUND");
        jdbc.update("""
                INSERT INTO subscription_payment_resolution_actions(resolution_id,farm_id,choice_version,choice,step,outcome,
                    paid_amount_vnd,actor_id,idempotency_key,request_fingerprint,evidence_reference,reason,recorded_at)
                VALUES (?,?,1,'MANUAL_REFUND',1,'REFUND_APPROVED',100,?,'approve',?,'INTERNAL-SECRET-APPROVAL','Fixture',?)
                """, resolution, farm, owner.getId(), HASH, Timestamp.from(AT.plusSeconds(1)));
        jdbc.update("UPDATE subscription_payment_resolutions SET state='REFUND_APPROVED' WHERE id=?", resolution);
        assertThat(read(request().param("kind", "MANUAL_REFUND")).path("items")).isEmpty();
        assertThat(read(request()).path("items").get(0).path("resolutionState").asText()).isEqualTo("REFUND_APPROVED");
        jdbc.update("""
                INSERT INTO subscription_payment_resolution_actions(resolution_id,farm_id,choice_version,choice,step,outcome,
                    paid_amount_vnd,actor_id,idempotency_key,request_fingerprint,evidence_reference,recorded_at)
                VALUES (?,?,1,'MANUAL_REFUND',2,'REFUND_RECORDED',100,?,'record',?,?,?)
                """, resolution, farm, owner.getId(), HASH, "INTERNAL-SECRET-" + resolution, Timestamp.from(AT.plusSeconds(2)));
        jdbc.update("UPDATE subscription_payment_resolutions SET state='REFUND_RECORDED' WHERE id=?", resolution);
        JsonNode result = read(request());
        assertThat(ids(result)).containsExactlyInAnyOrder("payment:" + paid, "refund:" + resolution + ":2");
        JsonNode refund = read(request().param("kind", "MANUAL_REFUND").param("status", "RECORDED"))
                .path("items").get(0);
        assertThat(refund.path("amount").asLong()).isEqualTo(-100);
        assertThat(refund.path("recordedAt").asText()).isEqualTo(AT.plusSeconds(2).toString());
        assertThat(refund.toString()).doesNotContain("INTERNAL-SECRET", "evidenceReference", "reason");
        assertThat(read(request().param("kind", "PROVIDER_PAYMENT")).path("items").get(0)
                .path("resolutionState").asText()).isEqualTo("REFUND_RECORDED");
    }

    @Test void resolvedPaymentCreditIsSeparateNonCashEvidenceNotAnotherReceipt() throws Exception {
        UUID order = order(farm, "UPGRADE"), quote = quote(order);
        UUID paid = event(order, "VERIFIED", AT, 100);
        UUID resolution = resolution(order, quote, paid, "FARM_CREDIT"), credit = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_credit_journal(id,farm_id,idempotency_key,request_fingerprint,kind,delta_vnd,
                    payment_resolution_id,created_at) VALUES (?,?,?,?,'PAID_RESOLUTION',100,?,?)
                """, credit, farm, credit.toString(), HASH, resolution, Timestamp.from(AT.plusSeconds(1)));
        JsonNode result = read(request());
        assertThat(ids(result)).containsExactly("credit:" + credit, "payment:" + paid);
        JsonNode row = result.path("items").get(0);
        assertThat(row.path("kind").asText()).isEqualTo("CREDIT_PAID_RESOLUTION");
        assertThat(row.path("status").asText()).isEqualTo("RECORDED");
        assertThat(row.path("orderId").asText()).isEqualTo(order.toString());
        assertThat(row.path("amount").asLong()).isEqualTo(100);
        assertThat(read(request().param("kind", "PROVIDER_PAYMENT")).path("items")).hasSize(1);
        assertThat(read(request().param("kind", "MANUAL_REFUND")).path("items")).isEmpty();
    }

    @Test void zeroCreditWithoutOrderDoesNotInventAnOrderOrReadCurrentCatalogNames() throws Exception {
        UUID term = UUID.randomUUID();
        jdbc.update("INSERT INTO subscription_credit_accounts(farm_id) VALUES (?)", farm);
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_origin)
                VALUES (?,?,?,?,?,'LEGACY_COMPAT')
                """, term, farm, PLAN, Timestamp.from(AT), Timestamp.from(AT.plusSeconds(86400)));
        UUID entry = credit("CONVERSION", 0, term, null, null, null);
        JsonNode result = read(request()).path("items");
        assertThat(result).hasSize(1);
        JsonNode row = result.get(0);
        assertThat(row.path("id").asText()).isEqualTo("credit:" + entry);
        assertThat(row.path("amount").asLong()).isZero();
        for (String nullable : new String[]{"orderId", "operation", "planCode", "planName", "planVersion"}) {
            assertThat(row.path(nullable).isNull() || row.path(nullable).isMissingNode()).as(nullable).isTrue();
        }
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
    private UUID quote(UUID order) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO subscription_credit_accounts(farm_id) VALUES (?) ON CONFLICT DO NOTHING", farm);
        jdbc.update("""
                INSERT INTO subscription_credit_reservations(id,farm_id,request_fingerprint,amount_vnd,expires_at)
                VALUES (?,?,?,0,CURRENT_TIMESTAMP+INTERVAL '1 day')
                """, id, farm, HASH);
        jdbc.update("""
                INSERT INTO subscription_upgrade_quotes(id,farm_id,actor_id,idempotency_key,request_fingerprint,source_fingerprint,
                    target_plan_id,target_plan_version,target_policy,target_policy_revision,target_offer,source_manifest,response_snapshot,
                    quoted_at,payment_deadline,checkout_order_id,status)
                SELECT ?,?,?,?, ?,?,id,0,entitlement_policy,entitlement_policy_revision,
                    '{"code":"SNAPSHOT","name":"Purchased snapshot"}'::jsonb,'[]'::jsonb,'{}'::jsonb,?,?,?,'CHECKOUT'
                FROM service_plans WHERE id=?
                """, id, farm, owner.getId(), id.toString(), HASH, HASH, Timestamp.from(AT), Timestamp.from(AT.plusSeconds(900)), order, PLAN);
        return id;
    }
    private UUID credit(String kind, long delta, UUID term, UUID reservation, UUID reversed, UUID quote) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_credit_journal(id,farm_id,idempotency_key,request_fingerprint,kind,delta_vnd,
                    source_term_id,reservation_id,reverses_entry_id,adjustment_quote_id,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """, id, farm, id.toString(), HASH, kind, delta, term, reservation, reversed, quote, Timestamp.from(AT));
        return id;
    }
    private UUID resolution(UUID order, UUID quote, UUID paid, String choice) {
        UUID settlement = UUID.randomUUID(), resolution = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_payment_settlements(id,subscription_order_id,payment_event_id,farm_id,status,
                    expected_amount,paid_amount,currency,created_at) VALUES (?,?,?,?,'VERIFIED_PENDING_APPLY',100,100,'VND',?)
                """, settlement, order, paid, farm, Timestamp.from(AT));
        // Deferred current-choice FK is resolved atomically, just like the production resolution command.
        var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        tx.executeWithoutResult(s -> {
            jdbc.update("""
                    INSERT INTO subscription_payment_resolutions(id,farm_id,order_id,quote_id,settlement_id,payment_event_id,
                        paid_amount_vnd,currency,source_fingerprint,current_version,state,created_at)
                    VALUES (?,?,?,?,?,?,100,'VND',?,1,'REQUESTED',?)
                    """, resolution, farm, order, quote, settlement, paid, HASH, Timestamp.from(AT));
            jdbc.update("""
                    INSERT INTO subscription_payment_resolution_choices(resolution_id,farm_id,version,actor_id,choice,reason,
                        idempotency_key,request_fingerprint,requested_at) VALUES (?,?,1,?,?,'Fixture','choice',?,?)
                    """, resolution, farm, owner.getId(), choice, HASH, Timestamp.from(AT));
        });
        return resolution;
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
