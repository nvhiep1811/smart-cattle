package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture.Actor;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmWorkerProfileIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void ownerChangesOnlySelectedMembershipAlias() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        Actor elsewhere = actor(worker.user(), b.farm(), "FIELD_WORKER");
        var accountBefore = accountRow(worker.user());
        var elsewhereBefore = memberRow(elsewhere.membership());
        var row = profile(a, worker.membership(), body("  Nguyễn Văn A  ", 0), 200);
        assertThat(row.path("farmDisplayName").asString()).isEqualTo("Nguyễn Văn A");
        assertThat(row.path("displayName").asString()).isEqualTo("Account name");
        assertThat(row.path("version").asLong()).isEqualTo(1);
        assertThat(accountRow(worker.user())).isEqualTo(accountBefore);
        assertThat(memberRow(elsewhere.membership())).isEqualTo(elsewhereBefore);
        assertThat(audits(worker.membership())).isEqualTo(1);
        var roster = json.readTree(mvc.perform(get("/farms/" + a.farm() + "/workers")
                        .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(roster.at("/data/items/0/farmDisplayName").asString()).isEqualTo("Nguyễn Văn A");
    }

    @Test void resetAndNoOpPreserveAccountAndSyncScope() throws Exception {
        Actor a = owner(), w = worker(a);
        var before = memberRow(w.membership());
        profile(a, w.membership(), body(null, 0), 200);
        assertThat(audits(w.membership())).isZero();
        profile(a, w.membership(), body("Local name", 0), 200);
        profile(a, w.membership(), body("Local name", 0), 409);
        var noOp = profile(a, w.membership(), body("Local name", 1), 200);
        assertThat(noOp.path("version").asLong()).isEqualTo(1);
        var reset = profile(a, w.membership(), body(null, 1), 200);
        assertThat(reset.path("farmDisplayName").isNull()).isTrue();
        assertThat(reset.path("version").asLong()).isEqualTo(2);
        assertThat(audits(w.membership())).isEqualTo(2);
        assertThat(memberRow(w.membership()).get("sync_scope_version")).isEqualTo(before.get("sync_scope_version"));
    }

    @Test void profileRejectsCrossFarmWrongRoleAndInactiveActor() throws Exception {
        Actor a = owner(), foreign = owner(), w = worker(a), foreignWorker = worker(foreign);
        for (UUID target : List.of(a.membership(), foreignWorker.membership(), UUID.randomUUID())) {
            profile(a, target, body("Name", 0), 404);
        }
        for (Actor forbidden : List.of(w, foreign)) {
            profile(new Actor(forbidden.user(), a.farm(), forbidden.membership(), forbidden.bearer()),
                    w.membership(), body("Name", 0), 403);
        }
        UUID admin = account(true);
        jdbc.update("update users set platform_role='SUPER_ADMIN' where id=?", admin);
        String adminToken = "Bearer " + jwt.generateToken(users.findById(admin).orElseThrow());
        profile(new Actor(admin, a.farm(), UUID.randomUUID(), adminToken), w.membership(), body("Name", 0), 403);
        mvc.perform(patch(route(a, w.membership())).contentType("application/json").content(body("Name", 0)))
                .andExpect(status().isUnauthorized());
        mvc.perform(patch(route(a, w.membership())).header("Authorization", a.bearer())
                .contentType("application/json").content(body("Name", 0))).andExpect(status().isBadRequest());
        mvc.perform(patch(route(a, w.membership())).header("Authorization", a.bearer())
                .header("X-Farm-Id", foreign.farm()).contentType("application/json").content(body("Name", 0)))
                .andExpect(status().isBadRequest());
        jdbc.update("update farm_memberships set status='DISABLED' where id=?", a.membership());
        profile(a, w.membership(), body("Name", 0), 403);
        assertThat(audits(w.membership())).isZero();
    }

    @Test void pendingAndDisabledWorkerAliasDoesNotChangeInvitationSeatOrOutbox() throws Exception {
        Actor a = owner();
        String username = "pending_" + UUID.randomUUID().toString().replace("-", "");
        var response = json.readTree(mvc.perform(post("/farms/" + a.farm() + "/workers")
                        .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm())
                        .contentType("application/json").content(json.writeValueAsString(Map.of(
                                "username", username, "email", username + "@example.test", "displayName", "Pending"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID membership = UUID.fromString(response.path("id").asString());
        UUID user = UUID.fromString(response.path("userId").asString());
        var account = accountRow(user);
        String invitation = jdbc.queryForObject("select row_to_json(i)::text from farm_worker_invitations i where membership_id=?",
                String.class, membership);
        String outbox = jdbc.queryForObject("select row_to_json(o)::text from email_outbox o where idempotency_key=(select email_key from farm_worker_invitations where membership_id=?)",
                String.class, membership);
        var row = profile(a, membership, body("Pending alias", 0), 200);
        assertThat(row.path("invitationPending").asBoolean()).isTrue();
        jdbc.update("update farm_memberships set status='DISABLED',version=version+1 where id=?", membership);
        profile(a, membership, body("Disabled alias", 2), 200);
        assertThat(accountRow(user)).isEqualTo(account);
        assertThat(jdbc.queryForObject("select row_to_json(i)::text from farm_worker_invitations i where membership_id=?",
                String.class, membership)).isEqualTo(invitation);
        assertThat(jdbc.queryForObject("select row_to_json(o)::text from email_outbox o where idempotency_key=(select email_key from farm_worker_invitations where membership_id=?)",
                String.class, membership)).isEqualTo(outbox);
        assertThat(memberRow(membership).get("sync_scope_version")).isEqualTo(0L);
    }

    @Test void selfProfileDoesNotOverwriteFarmAlias() throws Exception {
        Actor a = owner(), w = worker(a);
        profile(a, w.membership(), body("Farm name", 0), 200);
        mvc.perform(patch("/auth/me").header("Authorization", w.bearer()).contentType("application/json")
                .content("{\"displayName\":\"New account name\"}")).andExpect(status().isOk());
        var row = profile(a, w.membership(), body("Farm name", 1), 200);
        assertThat(row.path("displayName").asString()).isEqualTo("New account name");
        assertThat(row.path("farmDisplayName").asString()).isEqualTo("Farm name");
    }

    @Test void malformedJsonCannotSilentlyClearAliasOrChangeSecurityFields() throws Exception {
        for (String body : List.of("{\"expectedVersion\":0}", "{\"farmDisplayName\":null}",
                "{\"farmDisplayName\":null,\"farmDisplayName\":\"x\",\"expectedVersion\":0}",
                "{\"farmDisplayName\":\"x\",\"expectedVersion\":\"0\"}",
                "{\"farmDisplayName\":\"x\",\"expectedVersion\":0.0}",
                "{\"farmDisplayName\":\"x\",\"expectedVersion\":0,\"role\":\"FARM_OWNER\"}")) {
            Actor a = owner(), w = worker(a);
            profile(a, w.membership(), body, 400);
            assertThat(audits(w.membership())).isZero();
        }
    }

    @Test void profileRateLimitIsThirtyPerActorAndDoesNotBlockAnotherOwner() throws Exception {
        Actor a = owner(), w = worker(a);
        for (int i = 0; i < 30; i++) profile(a, w.membership(), body(null, 0), 200);
        profile(a, w.membership(), body(null, 0), 429);
        Actor b = owner(), second = worker(b);
        profile(b, second.membership(), body("Other owner", 0), 200);
        assertThat(audits(w.membership())).isZero();
    }
}
