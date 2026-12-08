package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture.Actor;

import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.farm-creation.enabled=true"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MultiFarmCreationIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void paidOwnerCreatesAnIsolatedActiveFarmAndCanListBoth() throws Exception {
        Actor actor = paidOwner(2);
        JsonNode result = data(create(actor, UUID.randomUUID().toString(),
                "{\"name\":\"  Second farm  \",\"address\":\" Road 2 \",\"provinceCode\":\"01\"}")
                .andExpect(status().isCreated()));
        UUID created = UUID.fromString(result.path("farmId").asString());
        UUID membership = UUID.fromString(result.path("membershipId").asString());
        assertThat(created).isNotEqualTo(actor.farm());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE user_id=? AND farm_role='FARM_OWNER'",
                Integer.class, actor.user())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT farm_id FROM farm_memberships WHERE id=? AND user_id=?",
                UUID.class, membership, actor.user())).isEqualTo(created);
        assertThat(jdbc.queryForObject("SELECT status FROM farms WHERE id=?", String.class, created)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE owner_user_id=?",
                Integer.class, actor.user())).isEqualTo(1);
        mvc.perform(get("/farms/{id}", created).header("Authorization", actor.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("Second farm"))
                .andExpect(jsonPath("$.data.countryCode").value("VN"));
        mvc.perform(get("/farms").header("Authorization", actor.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(2));
    }

    @Test void replayReturnsTheSameIdsAndConflictingBodyDoesNotCreateAnotherFarm() throws Exception {
        Actor actor = paidOwner(2);
        String key = UUID.randomUUID().toString(), body = "{\"name\":\"Second\"}";
        JsonNode first = data(create(actor, key, body).andExpect(status().isCreated()));
        JsonNode second = data(create(actor, key, body).andExpect(status().isCreated()));
        assertThat(second).isEqualTo(first);
        create(actor, key, "{\"name\":\"Different\"}").andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE user_id=? AND farm_role='FARM_OWNER'",
                Integer.class, actor.user())).isEqualTo(2);
    }

    @Test void workerCannotPromoteThemselvesByCreatingAFarm() throws Exception {
        Actor actor = actor("FIELD_WORKER");
        create(actor, UUID.randomUUID().toString(), "{\"name\":\"Forbidden\"}")
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE user_id=? AND farm_role='FARM_OWNER'",
                Integer.class, actor.user())).isZero();
    }

    @Test void capCountsOnlyActiveOwnedFarms() throws Exception {
        Actor actor = paidOwner(2);
        additional(actor, "SUSPENDED", "ACTIVE");
        additional(actor, "CLOSED", "ACTIVE");
        additional(actor, "ACTIVE", "DISABLED");
        create(actor, UUID.randomUUID().toString(), "{\"name\":\"Adds second active farm\"}")
                .andExpect(status().isCreated());
        create(actor, UUID.randomUUID().toString(), "{\"name\":\"Too many active farms\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FARM_LIMIT_REACHED"));
        assertThat(owned(actor)).isEqualTo(5);
    }

    @Test void existingOwnersAboveCapRemainReadableAndReplayAtCapDoesNotCountAgain() throws Exception {
        Actor actor = paidOwner(2);
        String key = UUID.randomUUID().toString(), body = "{\"name\":\"Second\"}";
        JsonNode result = data(create(actor, key, body).andExpect(status().isCreated()));
        for (int i = 0; i < 4; i++) additional(actor, "ACTIVE", "ACTIVE");
        assertThat(owned(actor)).isEqualTo(6);
        assertThat(data(create(actor, key, body).andExpect(status().isCreated()))).isEqualTo(result);
        create(actor, UUID.randomUUID().toString(), body).andExpect(status().isConflict());
        mvc.perform(get("/farms/{id}", actor.farm()).header("Authorization", actor.bearer()))
                .andExpect(status().isOk());
        assertThat(owned(actor)).isEqualTo(6);
    }

    @Test void unknownFieldsWrongTypesAndInvalidGeoAreRejectedWithoutSideEffects() throws Exception {
        for (String body : new String[]{"{}", "[]", "{\"name\":123}", "{\"name\":\" \"}",
                "{\"name\":\"Farm\",\"ownerId\":\"injected\"}", "{\"name\":\"Farm\",\"address\":false}",
                "{\"name\":\"Farm\",\"countryCode\":\"ZZ\"}",
                "{\"name\":\"Farm\",\"countryCode\":\"TH\",\"provinceCode\":\"01\"}",
                "{\"name\":\"Farm\",\"provinceCode\":\"99\"}",
                "{\"name\":\"" + "n".repeat(151) + "\"}", "{\"name\":\"Bad\\u0000name\"}"}) {
            Actor actor = actor("FARM_OWNER");
            create(actor, UUID.randomUUID().toString(), body).andExpect(status().isBadRequest());
            assertThat(owned(actor)).isEqualTo(1);
        }
    }

    @Test void foreignFarmUnverifiedAndPlatformAccountsCannotCreate() throws Exception {
        Actor owner = actor("FARM_OWNER"), other = actor("FARM_OWNER");
        createFrom(owner, other.farm(), UUID.randomUUID().toString(), "{\"name\":\"Forbidden\"}")
                .andExpect(status().isForbidden());
        for (String column : new String[]{"email_verified=false", "platform_role='SUPER_ADMIN'"}) {
            Actor actor = actor("FARM_OWNER");
            jdbc.update("UPDATE users SET " + column + " WHERE id=?", actor.user());
            create(actor, UUID.randomUUID().toString(), "{\"name\":\"Forbidden\"}")
                    .andExpect(status().isForbidden());
            assertThat(owned(actor)).isEqualTo(1);
        }
    }

    @Test void anonymousDisabledAndStaleTokensCannotCreateAndIdempotencyKeyIsMandatory() throws Exception {
        mvc.perform(post("/farms").contentType("application/json").content("{\"name\":\"No auth\"}"))
                .andExpect(status().isUnauthorized());
        for (String change : new String[]{"enabled=false", "token_version=token_version+1"}) {
            Actor actor = actor("FARM_OWNER");
            jdbc.update("UPDATE users SET " + change + " WHERE id=?", actor.user());
            create(actor, UUID.randomUUID().toString(), "{\"name\":\"Forbidden\"}")
                    .andExpect(status().isUnauthorized());
        }
        Actor actor = actor("FARM_OWNER");
        mvc.perform(post("/farms").header("Authorization", actor.bearer()).header("Idempotency-Key", UUID.randomUUID())
                .contentType("application/json").content("{\"name\":\"No farm selected\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FARM_LIMIT_REACHED"));
        mvc.perform(post("/farms").header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                .contentType("application/json").content("{\"name\":\"Missing key\"}"))
                .andExpect(status().isBadRequest());
        create(actor, "not-a-uuid", "{\"name\":\"Bad key\"}").andExpect(status().isBadRequest());
        assertThat(owned(actor)).isEqualTo(1);
    }

    @Test void foreignCountryAndNormalizedReplayUseTheExistingLocationPolicy() throws Exception {
        Actor actor = paidOwner(2);
        String key = UUID.randomUUID().toString();
        var first = data(create(actor, key, "{\"name\":\" New farm \",\"address\":\" \",\"countryCode\":\"TH\"}")
                .andExpect(status().isCreated()));
        assertThat(data(create(actor, key, "{\"name\":\"New farm\",\"countryCode\":\"TH\"}")
                .andExpect(status().isCreated()))).isEqualTo(first);
        mvc.perform(get("/farms/{id}", first.path("farmId").asString()).header("Authorization", actor.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.countryCode").value("TH"))
                .andExpect(jsonPath("$.data.provinceCode").doesNotExist());
    }

    @Test void replayCannotBypassResultFarmRevocationAndExpiredKeysNeverExecuteAgain() throws Exception {
        Actor actor = paidOwner(2);
        String key = UUID.randomUUID().toString(), body = "{\"name\":\"Second\"}";
        var result = data(create(actor, key, body).andExpect(status().isCreated()));
        UUID resultFarm = UUID.fromString(result.path("farmId").asString());
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", resultFarm);
        create(actor, key, body).andExpect(status().isForbidden());
        UUID expired = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_creation_receipts(user_id,command_key,request_hash,authorizing_farm_id,farm_id,membership_id,created_at)
                SELECT user_id,?,request_hash,authorizing_farm_id,?,?,CURRENT_TIMESTAMP-INTERVAL '91 days'
                FROM farm_creation_receipts WHERE user_id=? AND command_key=?
                """, expired, actor.farm(), actor.membership(), actor.user(), UUID.fromString(key));
        create(actor, expired.toString(), body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_REPLAY_EXPIRED"));
        assertThat(owned(actor)).isEqualTo(2);
    }

    @Test void defaultEnrollmentFailureRollsBackFarmMembershipAndReceipt() throws Exception {
        Actor actor = actor("FARM_OWNER");
        int before = jdbc.queryForObject("SELECT count(*) FROM farms", Integer.class);
        jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE is_default=true");
        try {
            create(actor, UUID.randomUUID().toString(), "{\"name\":\"Rollback\"}")
                    .andExpect(status().isServiceUnavailable());
        } finally { jdbc.update("UPDATE service_plans SET status='ACTIVE' WHERE is_default=true"); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farms", Integer.class)).isEqualTo(before);
        assertThat(owned(actor)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_creation_receipts WHERE user_id=?", Integer.class,
                actor.user())).isZero();
    }

    @Test void journalFailureRollsBackEverythingAndTheFarmStillHasAtMostOneOwner() throws Exception {
        Actor actor = paidOwner(2);
        int before = jdbc.queryForObject("SELECT count(*) FROM farms", Integer.class);
        String constraint = "fixture_creation_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("ALTER TABLE farm_creation_receipts ADD CONSTRAINT " + constraint
                + " CHECK (user_id <> '" + actor.user() + "'::uuid) NOT VALID");
        try {
            create(actor, UUID.randomUUID().toString(), "{\"name\":\"Rollback\"}").andExpect(status().isConflict());
        } finally { jdbc.execute("ALTER TABLE farm_creation_receipts DROP CONSTRAINT " + constraint); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farms", Integer.class)).isEqualTo(before);
        assertThat(owned(actor)).isEqualTo(1);
        Actor other = actor("FARM_OWNER");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO farm_memberships(id,user_id,farm_id,farm_role) VALUES (?,?,?,'FARM_OWNER')
                """, UUID.randomUUID(), other.user(), actor.farm()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void creationReceiptIsMetadataOnlyAndImmutable() throws Exception {
        Actor actor = paidOwner(2);
        created(actor);
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema=current_schema() AND table_name='farm_creation_receipts'
                """, String.class)).containsExactlyInAnyOrder("user_id", "command_key", "request_hash",
                "authorizing_farm_id", "farm_id", "membership_id", "created_at", "fingerprint_version",
                "initial_farm_status", "initial_access_state");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM farm_creation_receipts WHERE user_id=?", actor.user()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void successfulReplaysAreThrottledByActorEvenWhenTheIpChanges() throws Exception {
        Actor actor = paidOwner(2);
        String key = UUID.randomUUID().toString(), body = "{\"name\":\"Once\"}";
        for (int i = 0; i < 5; i++) create(actor, key, body).andExpect(status().isCreated());
        mvc.perform(post("/farms").header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm()).header("Idempotency-Key", key)
                .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                .contentType("application/json").content(body)).andExpect(status().isTooManyRequests());
        assertThat(owned(actor)).isEqualTo(2);
    }
}
