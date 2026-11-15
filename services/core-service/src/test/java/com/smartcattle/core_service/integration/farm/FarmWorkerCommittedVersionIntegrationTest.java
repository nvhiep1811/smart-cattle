package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** F09: exercise the real HTTP transaction boundary, not a test-owned outer transaction. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmWorkerCommittedVersionIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void profileOnlyResponseContainsThePersistedVersionAfterCommit() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        var accountBefore = accountRow(worker.user());
        assertNoOuterTransaction();

        JsonNode response = profile(owner, worker.membership(), profileBody(0, "0987654321"), 200);

        assertThat(memberRow(worker.membership()).get("version")).isEqualTo(1L);
        assertThat(response.path("version").asLong()).as("response must report the committed membership version")
                .isEqualTo(1L);
        assertThat(readWorker(owner, worker).path("version").asLong()).isEqualTo(1L);
        assertThat(response.path("phone").asString()).isEqualTo("0987654321");
        assertThat(response.path("farmDisplayName").isNull()).isTrue();
        assertThat(accountRow(worker.user())).isEqualTo(accountBefore);
        assertThat(audits(worker.membership())).isEqualTo(1);
    }

    @Test void profileResponseVersionCanImmediatelyGuardTheNextHttpWrite() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        assertNoOuterTransaction();
        JsonNode first = profile(owner, worker.membership(), profileBody(0, "0987654321"), 200);

        JsonNode second = profile(owner, worker.membership(),
                profileBody(first.path("version").asLong(), "0987654322"), 200);

        assertThat(second.path("version").asLong()).isEqualTo(2L);
        assertThat(memberRow(worker.membership()).get("version")).isEqualTo(2L);
        assertThat(readWorker(owner, worker).path("phone").asString()).isEqualTo("0987654322");
        assertThat(audits(worker.membership())).isEqualTo(2);
        profile(owner, worker.membership(), profileBody(0, "0987654323"), 409);
        assertThat(audits(worker.membership())).isEqualTo(2);
    }

    @Test void aliasOnlyNoOpStillDoesNotIncrementVersionOrCreateHistory() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        var before = memberRow(worker.membership());
        assertNoOuterTransaction();

        JsonNode response = profile(owner, worker.membership(), body(null, 0), 200);

        assertThat(response.path("version").asLong()).isZero();
        assertThat(memberRow(worker.membership())).isEqualTo(before);
        assertThat(audits(worker.membership())).isZero();
    }

    @Test void changingAliasWithProfileIncrementsExactlyOnce() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        assertNoOuterTransaction();

        JsonNode response = profile(owner, worker.membership(),
                "{\"farmDisplayName\":\"Local alias\",\"expectedVersion\":0,\"phone\":\"0987654321\"}", 200);

        assertThat(response.path("version").asLong()).isEqualTo(1L);
        assertThat(memberRow(worker.membership()).get("version")).isEqualTo(1L);
        assertThat(audits(worker.membership())).isEqualTo(1);
    }

    @Test void alreadyDisabledOffboardResponseContainsThePersistedVersionAfterCommit() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", worker.membership());
        assertNoOuterTransaction();

        JsonNode response = offboard(owner, worker);

        assertThat(memberRow(worker.membership()).get("version")).isEqualTo(1L);
        assertThat(response.path("version").asLong()).as("offboard must not return the pre-increment version")
                .isEqualTo(1L);
        assertThat(response.path("state").asString()).isEqualTo("LEFT");
        assertThat(response.path("status").asString()).isEqualTo("DISABLED");
        assertThat(readWorker(owner, worker).path("version").asLong()).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE source_id=? AND action='OFFBOARD'",
                Integer.class, worker.membership())).isEqualTo(1);
    }

    @Test void activeOffboardStillIncrementsExactlyOnce() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        assertNoOuterTransaction();

        JsonNode response = offboard(owner, worker);

        assertThat(response.path("version").asLong()).isEqualTo(1L);
        assertThat(memberRow(worker.membership()).get("version")).isEqualTo(1L);
        assertThat(response.path("state").asString()).isEqualTo("LEFT");
    }

    @Test void profileAuditFailureRollsBackProfileAndImmediateVersionIncrementTogether() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        String schema = jdbc.queryForObject("SELECT current_schema()", String.class);
        assertThat(schema).matches("agent_quota_it_[a-f0-9]{32}");
        String constraint = "f09_audit_" + UUID.randomUUID().toString().replace("-", "");
        assertNoOuterTransaction();
        jdbc.execute("ALTER TABLE " + schema + ".operations_audit_logs ADD CONSTRAINT " + constraint
                + " CHECK (source_id <> '" + worker.membership() + "'::uuid) NOT VALID");
        try {
            profile(owner, worker.membership(), profileBody(0, "0987654321"), 409);
        } finally {
            jdbc.execute("ALTER TABLE " + schema + ".operations_audit_logs DROP CONSTRAINT " + constraint);
        }

        assertThat(memberRow(worker.membership()).get("version")).isEqualTo(0L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_worker_profiles WHERE membership_id=?",
                Integer.class, worker.membership())).isZero();
        assertThat(audits(worker.membership())).isZero();
        profile(owner, worker.membership(), profileBody(0, "0987654321"), 200);
        assertThat(memberRow(worker.membership()).get("version")).isEqualTo(1L);
    }

    private String profileBody(long version, String phone) {
        return "{\"farmDisplayName\":null,\"expectedVersion\":" + version + ",\"phone\":\"" + phone + "\"}";
    }

    private JsonNode offboard(Actor owner, Actor worker) throws Exception {
        return json.readTree(mvc.perform(post("/farms/" + owner.farm() + "/workers/" + worker.membership() + "/offboard")
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .contentType("application/json").content("""
                                {"leftOn":"2026-11-13","reason":"RESIGNED","note":"F09 regression","expectedVersion":0}
                                """))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    private JsonNode readWorker(Actor owner, Actor worker) throws Exception {
        return json.readTree(mvc.perform(get("/farms/" + owner.farm() + "/workers/" + worker.membership())
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    private void assertNoOuterTransaction() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }
}
