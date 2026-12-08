package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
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
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.account-onboarding.enabled=true", "app.subscription.changes.scan-delay=PT24H"})
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmRestrictedAccessIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    private User owner;
    private User worker;
    private UUID farm;

    @BeforeEach void setup() {
        owner = account(); worker = account(); farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Restricted access fixture')", farm);
        membership(owner, "FARM_OWNER"); membership(worker, "FIELD_WORKER");
    }

    @Test void activeFarmUsesOwnerFreeCoverageWithoutAnOldFarmSubscription() throws Exception {
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessState").value("FREE"))
                .andExpect(jsonPath("$.data.effective.state").value("EXPLICIT"));
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(worker)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessState").value("FREE"));
        mvc.perform(get("/farms/{farm}/subscription/orders", farm).header("Authorization", bearer(worker)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(account())))
                .andExpect(status().isForbidden());
    }

    @Test void ownerCanReadAndEditTheSetupOfAnActiveFarm() throws Exception {
        mvc.perform(get("/farms/{farm}/setup", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(0))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"name\":\"  Updated setup  \",\"address\":\"New address\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("Updated setup"))
                .andExpect(jsonPath("$.data.version").value(1)).andExpect(jsonPath("$.data.status").value("ACTIVE"));
    }

    @Test void setupIsDeniedToWorkersAndOtherAccounts() throws Exception {
        for (User caller : new User[]{worker, account()}) {
            mvc.perform(get("/farms/{farm}/setup", farm).header("Authorization", bearer(caller))).andExpect(status().isForbidden());
            mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(caller))
                            .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON)
                            .content("{\"expectedVersion\":0,\"name\":\"Wrong actor\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test void setupReplayReturnsOriginalSnapshotButNewRequestNeedsCurrentVersion() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"expectedVersion\":0,\"name\":\"First setup\"}";
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1));
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"address\":\"Later update\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(2));
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.address").doesNotExist());
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"name\":\"Different payload\"}"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=? AND action='FARM_SETUP_UPDATED'",
                Integer.class, farm)).isEqualTo(2);
    }

    @Test void setupReplayCannotBypassRevokedMembership() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"expectedVersion\":0,\"name\":\"Authorized update\"}";
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, owner.getId());
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
    }

    @Test void expiredSetupReceiptIsATombstoneAndNeverExecutesAgain() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"expectedVersion\":0,\"address\":\"Recorded address\"}";
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk());
        jdbc.update("UPDATE cattle_command_receipts SET response=NULL,response_redacted_at=CURRENT_TIMESTAMP WHERE farm_id=? AND command_key=?", farm, key);
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_REPLAY_EXPIRED"));
        assertThat(jdbc.queryForObject("SELECT version FROM farms WHERE id=?", Long.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=? AND action='FARM_SETUP_UPDATED'", Integer.class, farm)).isEqualTo(1);
    }

    @Test void setupRejectsPrivilegeFieldsCoercedTypesMissingVersionAndInconsistentLocation() throws Exception {
        for (String body : new String[]{
                "{\"expectedVersion\":0,\"status\":\"ACTIVE\"}",
                "{\"expectedVersion\":0,\"ownerId\":\"forged\"}",
                "{\"expectedVersion\":0,\"name\":123}",
                "{\"expectedVersion\":\"0\",\"name\":\"Coerced\"}",
                "{\"expectedVersion\":0.5,\"name\":\"Fraction\"}",
                "{\"name\":\"No version\"}",
                "{\"expectedVersion\":0,\"name\":null}",
                "{\"expectedVersion\":0}",
                "{\"expectedVersion\":0,\"countryCode\":\"US\",\"provinceCode\":\"79\"}"}) {
            mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                            .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("SELECT version FROM farms WHERE id=?", Long.class, farm)).isZero();
    }

    @Test void stoppedFarmCannotUseSetupAsReactivationPath() throws Exception {
        for (String state : new String[]{"SUSPENDED", "CLOSED"}) {
            jdbc.update("UPDATE farms SET status=? WHERE id=?", state, farm);
            mvc.perform(get("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))).andExpect(status().isForbidden());
            mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                            .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON)
                            .content("{\"expectedVersion\":0,\"name\":\"No reactivation\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    private User account() {
        String name = "read_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("fixture-only").build());
    }
    private void membership(User user, String role) {
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)", UUID.randomUUID(), farm, user.getId(), role);
    }
    private String bearer(User user) { return "Bearer " + tokens.generateToken(user); }
}
