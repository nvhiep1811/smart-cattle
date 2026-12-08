package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.auth.dto.PasswordLoginRequest;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.time.LocalDate;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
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
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Existing-account consent is not account activation, password recovery, or an Owner role assignment. */
@SpringBootTest(properties = {
        "app.farm.existing-worker-invitations-enabled=true",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ExistingWorkerInvitationIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired EmailOutboxPayloadCipher cipher;
    @Autowired AuthService auth;
    @Autowired PasswordService passwords;
    @Autowired EntitlementUsageRepository usage;

    @Test void noEmailCodeRequiresTargetLoginAndConsentWithoutChangingTheAccount() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        jdbc.update("UPDATE users SET email=NULL WHERE id=?", worker.user());
        var before = accountRow(worker.user());
        var invite = issueCode(b, username(worker), UUID.randomUUID().toString());
        String code = invite.path("code").asString();
        assertThat(code).matches("[A-Z2-9]{4}-[A-Z2-9]{4}");
        assertThat(countMembership(b.farm(), worker.user())).isZero();
        mvc.perform(post("/account/worker-invitations/accept").contentType("application/json")
                .content(json.writeValueAsString(Map.of("code", code)))).andExpect(status().isUnauthorized());
        var accepted = accept(worker.bearer(), Map.of("code", code), 200);
        assertThat(accepted.path("farmId").asString()).isEqualTo(b.farm().toString());
        assertThat(accepted.has("token")).isFalse();
        assertThat(countMembership(b.farm(), worker.user())).isEqualTo(1);
        assertThat(accountRow(worker.user())).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT farm_role FROM farm_memberships WHERE farm_id=? AND user_id=?",
                String.class, b.farm(), worker.user())).isEqualTo("FIELD_WORKER");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_mailbox_proofs WHERE user_id=?",
                Integer.class, worker.user())).isZero();
    }

    @Test void oneWorkerCanConsentToFarmsBelongingToDifferentOwners() throws Exception {
        Actor a = owner(), b = owner(), c = owner(), worker = worker(a);
        var first = issueCode(b, username(worker), UUID.randomUUID().toString());
        var second = issueCode(c, username(worker), UUID.randomUUID().toString());
        accept(worker.bearer(), Map.of("code", first.path("code").asString()), 200);
        accept(worker.bearer(), Map.of("code", second.path("code").asString()), 200);
        assertThat(countMembership(a.farm(), worker.user())).isEqualTo(1);
        assertThat(countMembership(b.farm(), worker.user())).isEqualTo(1);
        assertThat(countMembership(c.farm(), worker.user())).isEqualTo(1);
    }

    @Test void wrongAccountCannotConsumeTheInvitation() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a), stranger = worker(a);
        var invite = issueCode(b, username(worker), UUID.randomUUID().toString());
        var payload = Map.of("code", invite.path("code").asString());
        accept(stranger.bearer(), payload, 403);
        assertThat(countMembership(b.farm(), stranger.user())).isZero();
        accept(worker.bearer(), payload, 200);
    }

    @Test void anOwnerCanConsentAsAWorkerElsewhereWithoutChangingTheirOwnedFarm() throws Exception {
        Actor a = owner(), b = owner();
        var original = memberRow(a.membership());
        var issued = issueCode(b, username(a), UUID.randomUUID().toString());
        accept(a.bearer(), Map.of("code", issued.path("code").asString()), 200);
        assertThat(memberRow(a.membership())).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT farm_role FROM farm_memberships WHERE farm_id=? AND user_id=?",
                String.class, b.farm(), a.user())).isEqualTo("FIELD_WORKER");
    }

    @Test void emailConsentRequiresBothTheTargetLoginAndTheMailboxToken() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        String email = (String) accountRow(worker.user()).get("email");
        var issued = issue(b, Map.of("channel", "EMAIL", "intent", "JOIN", "email", email), UUID.randomUUID().toString());
        assertThat(issued.path("code").isNull() || issued.path("code").isMissingNode()).isTrue();
        byte[] secret = jdbc.queryForObject("""
                SELECT o.secret_payload FROM email_outbox o JOIN farm_membership_invitations i
                    ON i.email_key=o.idempotency_key WHERE i.id=?
                """, byte[].class, UUID.fromString(issued.path("id").asString()));
        String url = cipher.decrypt(secret).get("actionUrl");
        assertThat(url).startsWith("https://smartcattle.test/membership-invitation#token=");
        String token = url.substring(url.indexOf("#token=") + 7);
        mvc.perform(get("/account/worker-invitations").header("Authorization", worker.bearer()))
                .andExpect(status().isOk()).andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .contains(b.farm().toString()).doesNotContain(token));
        accept(worker.bearer(), Map.of("token", token), 200);
        assertThat(jdbc.queryForObject("SELECT provenance FROM account_mailbox_proofs WHERE user_id=?",
                String.class, worker.user())).isEqualTo("WORKER_EMAIL");
    }

    @Test void revokedInvitationCannotCreateAMembership() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        var issued = issueCode(b, username(worker), UUID.randomUUID().toString());
        mvc.perform(delete("/farms/{farm}/worker-invitations/{id}", b.farm(), issued.path("id").asString())
                        .header("Authorization", b.bearer()).header("X-Farm-Id", b.farm()))
                .andExpect(status().isOk());
        accept(worker.bearer(), Map.of("code", issued.path("code").asString()), 400);
        assertThat(countMembership(b.farm(), worker.user())).isZero();
    }

    @Test void anExpiredBoundInvitationCannotCreateAMembershipOrKeepASeat() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        var original = issueCode(b, username(worker), UUID.randomUUID().toString());
        UUID id = UUID.fromString(original.path("id").asString());
        mvc.perform(delete("/farms/{farm}/worker-invitations/{id}", b.farm(), id)
                        .header("Authorization", b.bearer()).header("X-Farm-Id", b.farm())).andExpect(status().isOk());
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest("membership-join:CODE:ABCDEFGH".getBytes(StandardCharsets.UTF_8)));
        // Insert an expired fixture; do not bypass the production binding/expiry immutability trigger.
        jdbc.update("""
                INSERT INTO farm_membership_invitations
                SELECT (jsonb_populate_record(NULL::farm_membership_invitations,
                    to_jsonb(i)||jsonb_build_object('id',?::text,'token_hash',?::text,'request_key',?::text,'email_key',?::text,
                        'status','PENDING','created_at',CURRENT_TIMESTAMP-INTERVAL '25 hours',
                        'updated_at',CURRENT_TIMESTAMP-INTERVAL '25 hours','expires_at',CURRENT_TIMESTAMP-INTERVAL '1 hour'))).*
                FROM farm_membership_invitations i WHERE i.id=?
                """, UUID.randomUUID().toString(), hash, UUID.randomUUID().toString(), "expired-invite:" + UUID.randomUUID(), id);
        accept(worker.bearer(), Map.of("code", "ABCD-EFGH"), 400);
        assertThat(countMembership(b.farm(), worker.user())).isZero();
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isZero();
    }

    @Test void acceptedReplayReturnsTheSameMembershipButNeverReopensAnOffboardedMembership() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        var issued = issueCode(b, username(worker), UUID.randomUUID().toString());
        var payload = Map.of("code", issued.path("code").asString());
        var first = accept(worker.bearer(), payload, 200);
        assertThat(accept(worker.bearer(), payload, 200)).isEqualTo(first);
        String membership = first.path("membershipId").asString();
        mvc.perform(post("/farms/{farm}/workers/{member}/offboard", b.farm(), membership)
                        .header("Authorization", b.bearer()).header("X-Farm-Id", b.farm())
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "expectedVersion", 0, "leftOn", LocalDate.now().toString(), "reason", "RESIGNED"))))
                .andExpect(status().isOk());
        accept(worker.bearer(), payload, 403);
        assertThat(jdbc.queryForObject("SELECT status FROM farm_memberships WHERE id=?", String.class,
                UUID.fromString(membership))).isEqualTo("DISABLED");
    }

    @Test void ownerAuthorityIsCheckedAgainWhenTheWorkerAccepts() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        var issued = issueCode(b, username(worker), UUID.randomUUID().toString());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED',version=version+1 WHERE id=?", b.membership());
        accept(worker.bearer(), Map.of("code", issued.path("code").asString()), 403);
        assertThat(countMembership(b.farm(), worker.user())).isZero();
    }

    @Test void joinCodeIsNotAnAccountActivationOrPasswordResetCapability() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        var before = accountRow(worker.user());
        var issued = issueCode(b, username(worker), UUID.randomUUID().toString());
        mvc.perform(post("/auth/worker-activations/accept").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", issued.path("code").asString(),
                                "password", "UnrelatedNewPass123!"))))
                .andExpect(status().isBadRequest());
        assertThat(accountRow(worker.user())).isEqualTo(before);
        accept(worker.bearer(), Map.of("code", issued.path("code").asString()), 200);
    }

    @Test void neutralIssuanceDoesNotDiscloseTargetIdentityAndShowsCodesOnlyOnce() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        String key = UUID.randomUUID().toString();
        var known = issueCode(b, username(worker), key);
        var unknown = issueCode(b, "absent_" + UUID.randomUUID().toString().replace("-", ""), UUID.randomUUID().toString());
        assertThat(known.propertyNames()).containsExactlyInAnyOrderElementsOf(unknown.propertyNames());
        assertThat(known.toString()).doesNotContain(worker.user().toString(), username(worker), a.farm().toString());
        assertThat(unknown.path("code").asString()).matches("[A-Z2-9]{4}-[A-Z2-9]{4}");
        var replay = issueCode(b, username(worker), key);
        assertThat(replay.path("id").asString()).isEqualTo(known.path("id").asString());
        assertThat(replay.path("code").isNull() || replay.path("code").isMissingNode()).isTrue();
    }

    @Test void targetRequestLimitAlsoBoundsNeutralDuplicateReservationsAndDoesNotChargeReplay() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        String key = UUID.randomUUID().toString();
        issueCode(b, username(worker), key);
        issueCode(b, username(worker), key); // Receipt replay is not another target request.
        issueCode(b, username(worker), UUID.randomUUID().toString());
        issueCode(b, username(worker), UUID.randomUUID().toString());
        mvc.perform(post("/farms/{farm}/worker-invitations", b.farm())
                        .with(r -> { r.setRemoteAddr(b.user().toString()); return r; })
                        .header("Authorization", b.bearer()).header("X-Farm-Id", b.farm())
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("channel", "CODE", "intent", "JOIN", "username", username(worker)))))
                .andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_membership_invitations WHERE farm_id=?",
                Integer.class, b.farm())).isEqualTo(3);
    }

    @Test void recipientCanDeclineWithoutJoiningAndAnUnrelatedAccountCannotDecline() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a), stranger = worker(a);
        var invitation = issueCode(b, username(worker), UUID.randomUUID().toString());
        String route = "/account/worker-invitations/" + invitation.path("id").asString() + "/decline";
        mvc.perform(post(route).header("Authorization", stranger.bearer())).andExpect(status().isForbidden());
        mvc.perform(post(route).header("Authorization", worker.bearer())).andExpect(status().isOk());
        mvc.perform(post(route).header("Authorization", worker.bearer())).andExpect(status().isOk());
        accept(worker.bearer(), Map.of("code", invitation.path("code").asString()), 400);
        assertThat(countMembership(b.farm(), worker.user())).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_membership_invitations WHERE id=?", String.class,
                UUID.fromString(invitation.path("id").asString()))).isEqualTo("DECLINED");
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isZero();
    }

    @Test void payloadCannotSupplyIdentityRoleOrDuplicateFieldsAndIsBoundedBeforeParsing() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        String base = "{\"channel\":\"CODE\",\"intent\":\"JOIN\",\"username\":\"" + username(worker) + "\"";
        for (String body : List.of(base + ",\"role\":\"FARM_OWNER\"}", base + ",\"username\":\"another\"}",
                base + ",\"targetUserId\":\"" + worker.user() + "\"}")) {
            mvc.perform(post("/farms/{farm}/worker-invitations", b.farm())
                            .with(r -> { r.setRemoteAddr(b.user().toString()); return r; })
                            .header("Authorization", b.bearer()).header("X-Farm-Id", b.farm())
                            .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/account/worker-invitations/accept").header("Authorization", worker.bearer())
                        .contentType("application/json").content(" ".repeat(16385)))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(post("/farms/{farm}/worker-invitations", b.farm())
                        .header("Authorization", b.bearer()).header("X-Farm-Id", b.farm())
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json").content(" ".repeat(16385)))
                .andExpect(status().isPayloadTooLarge());
    }

    @Test void legacyOwnerRehireCannotReactivateAWorkerWithoutTheirConsent() throws Exception {
        Actor a = owner(), worker = worker(a);
        mvc.perform(post("/farms/{farm}/workers/{member}/offboard", a.farm(), worker.membership())
                        .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "expectedVersion", 0, "leftOn", LocalDate.now().toString(), "reason", "RESIGNED"))))
                .andExpect(status().isOk());
        long version = ((Number) memberRow(worker.membership()).get("version")).longValue();
        mvc.perform(post("/farms/{farm}/workers/{member}/rehire", a.farm(), worker.membership())
                        .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                        .contentType("application/json").content(json.writeValueAsString(Map.of("expectedVersion", version))))
                .andExpect(status().isConflict());
        assertThat(memberRow(worker.membership()).get("status")).isEqualTo("DISABLED");
    }

    @Test void explicitRehireNeedsFreshWorkerConsentAndKeepsTheOriginalMembershipAndEmploymentAudit() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        Actor elsewhere = actor(worker.user(), b.farm(), "FIELD_WORKER");
        var otherBefore = memberRow(elsewhere.membership());
        mvc.perform(post("/farms/{farm}/workers/{member}/offboard", a.farm(), worker.membership())
                        .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "expectedVersion", 0, "leftOn", LocalDate.now().toString(), "reason", "RESIGNED"))))
                .andExpect(status().isOk());
        jdbc.update("UPDATE farm_worker_profiles SET start_date=DATE '2025-01-01' WHERE membership_id=?", worker.membership());
        long version = ((Number) memberRow(worker.membership()).get("version")).longValue();
        var issued = issue(a, Map.of("channel", "CODE", "intent", "REHIRE", "username", username(worker),
                "membershipId", worker.membership(), "expectedVersion", version, "reason", "New season",
                "startDate", LocalDate.now().toString(), "employmentType", "SEASONAL"), UUID.randomUUID().toString());
        var consent = Map.of("code", issued.path("code").asString());
        assertThat(memberRow(worker.membership()).get("status")).isEqualTo("DISABLED");
        accept(worker.bearer(), consent, 403);
        assertThat(memberRow(worker.membership()).get("status")).isEqualTo("DISABLED");
        var account = users.findById(worker.user()).orElseThrow();
        account.setPassword(passwords.encode("FixturePrivatePass123!")); users.saveAndFlush(account);
        var login = new PasswordLoginRequest(); login.setUsernameOrEmail(account.getUsername());
        login.setPassword("FixturePrivatePass123!");
        var fresh = auth.passwordLogin(login);
        var accepted = accept("Bearer " + fresh.getToken(), consent, 200);
        assertThat(accepted.path("membershipId").asString()).isEqualTo(worker.membership().toString());
        assertThat(countMembership(a.farm(), worker.user())).isEqualTo(1);
        assertThat(memberRow(elsewhere.membership())).isEqualTo(otherBefore);
        assertThat(jdbc.queryForObject("SELECT employment_type FROM farm_worker_profiles WHERE membership_id=?",
                String.class, worker.membership())).isEqualTo("SEASONAL");
        assertThat(jdbc.queryForObject("SELECT left_on FROM farm_worker_profiles WHERE membership_id=?",
                LocalDate.class, worker.membership())).isNull();
        assertThat(jdbc.queryForObject("""
                SELECT detail FROM operations_audit_logs WHERE source_id=? AND action='REHIRE_ACCEPTED'
                """, String.class, worker.membership())).contains("2025-01-01", "RESIGNED", "New season");
    }

    private JsonNode issueCode(Actor owner, String username, String key) throws Exception {
        return issue(owner, Map.of("channel", "CODE", "intent", "JOIN", "username", username), key);
    }

    private JsonNode issue(Actor owner, Map<String, ?> payload, String key) throws Exception {
        String response = mvc.perform(post("/farms/{farm}/worker-invitations", owner.farm())
                        .with(request -> { request.setRemoteAddr(owner.user().toString()); return request; })
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", key).contentType("application/json").content(json.writeValueAsString(payload)))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data");
    }

    private JsonNode accept(String bearer, Map<String, ?> payload, int expected) throws Exception {
        String response = mvc.perform(post("/account/worker-invitations/accept")
                        .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                        .header("Authorization", bearer).contentType("application/json").content(json.writeValueAsString(payload)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data");
    }

    private String username(Actor actor) { return (String) accountRow(actor.user()).get("username"); }

    private int countMembership(UUID farm, UUID user) {
        return jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE farm_id=? AND user_id=?",
                Integer.class, farm, user);
    }

    @Test @Transactional
    void suspendedFarmCannotConsumeReservedJoinSeatAndLeavesInvitationAndAuditUnchanged() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        var issued = issueCode(b, username(worker), UUID.randomUUID().toString());
        UUID invitation = UUID.fromString(issued.path("id").asString());
        var before = jdbc.queryForMap("SELECT * FROM farm_membership_invitations WHERE id=?", invitation);
        long auditBefore = jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=?", Long.class, b.farm());
        suspend(b.farm());

        accept(worker.bearer(), Map.of("code", issued.path("code").asString()), 403);

        assertThat(countMembership(b.farm(), worker.user())).isZero();
        assertThat(jdbc.queryForMap("SELECT * FROM farm_membership_invitations WHERE id=?", invitation)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=?", Long.class, b.farm()))
                .isEqualTo(auditBefore);
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test @Transactional
    void suspendedFarmCannotConsumeRehireReservationOrChangeEmployment() throws Exception {
        Actor a = owner(), worker = worker(a);
        mvc.perform(post("/farms/{farm}/workers/{member}/offboard", a.farm(), worker.membership())
                        .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "expectedVersion", 0, "leftOn", LocalDate.now().toString(), "reason", "RESIGNED"))))
                .andExpect(status().isOk());
        long version = ((Number) memberRow(worker.membership()).get("version")).longValue();
        var issued = issue(a, Map.of("channel", "CODE", "intent", "REHIRE", "username", username(worker),
                "membershipId", worker.membership(), "expectedVersion", version, "reason", "New season",
                "startDate", LocalDate.now().toString()), UUID.randomUUID().toString());
        // Use a genuinely fresh login: an old membership origin would fail even before this fix.
        var account = users.findById(worker.user()).orElseThrow();
        account.setPassword(passwords.encode("FixturePrivatePass123!")); users.saveAndFlush(account);
        var login = new PasswordLoginRequest(); login.setUsernameOrEmail(account.getUsername());
        login.setPassword("FixturePrivatePass123!");
        String fresh = "Bearer " + auth.passwordLogin(login).getToken();
        users.flush();
        var membershipBefore = memberRow(worker.membership());
        var employmentBefore = jdbc.queryForMap("SELECT * FROM farm_worker_profiles WHERE membership_id=?", worker.membership());
        var invitationBefore = jdbc.queryForMap("SELECT * FROM farm_membership_invitations WHERE id=?",
                UUID.fromString(issued.path("id").asString()));
        suspend(a.farm());

        accept(fresh, Map.of("code", issued.path("code").asString()), 403);

        assertThat(memberRow(worker.membership())).isEqualTo(membershipBefore);
        assertThat(jdbc.queryForMap("SELECT * FROM farm_worker_profiles WHERE membership_id=?", worker.membership()))
                .isEqualTo(employmentBefore);
        assertThat(jdbc.queryForMap("SELECT * FROM farm_membership_invitations WHERE id=?",
                UUID.fromString(issued.path("id").asString()))).isEqualTo(invitationBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE source_id=? AND action='REHIRE_ACCEPTED'",
                Integer.class, worker.membership())).isZero();
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isEqualTo(1);
    }

    @Test @Transactional
    void acceptedReplayStillWorksAfterReturningToFreeWithoutAnotherSeatOrAudit() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        var issued = issueCode(b, username(worker), UUID.randomUUID().toString());
        var payload = Map.of("code", issued.path("code").asString());
        var accepted = accept(worker.bearer(), payload, 200);
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        expiredPaidPlan(b.user());

        assertThat(accept(worker.bearer(), payload, 200)).isEqualTo(accepted);

        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE source_id=? AND action='JOIN_ACCEPTED'",
                Integer.class, UUID.fromString(accepted.path("membershipId").asString()))).isEqualTo(1);
    }

    @Test @Transactional
    void ownerBackOnFreeCanRevokePendingInvitationAndReleaseItsSeat() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        var issued = issueCode(b, username(worker), UUID.randomUUID().toString());
        expiredPaidPlan(b.user());
        mvc.perform(delete("/farms/{farm}/worker-invitations/{id}", b.farm(), issued.path("id").asString())
                        .header("Authorization", b.bearer()).header("X-Farm-Id", b.farm()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM farm_membership_invitations WHERE id=?", String.class,
                UUID.fromString(issued.path("id").asString()))).isEqualTo("REVOKED");
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isZero();
    }

    private void suspend(UUID farm) {
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
    }

    private void expiredPaidPlan(UUID owner) {
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,
                    effective_at,expires_at,policy_snapshot,policy_revision)
                SELECT ?,?,plan_id,cows,1240000,CURRENT_TIMESTAMP-INTERVAL '373 days',
                    CURRENT_TIMESTAMP-INTERVAL '8 days',policy,revision FROM owner_free_offer
                """, UUID.randomUUID(), owner);
    }
}
