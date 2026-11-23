package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.auth.dto.ForgotPasswordRequest;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.PasswordResetDelivery;
import com.smartcattle.core_service.domain.auth.service.PasswordResetRedisService;
import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CODE activates an account, not an Owner-supplied mailbox. Delivery is the only fake boundary. */
@SpringBootTest(properties = {
        "app.farm.existing-worker-invitations-enabled=false",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NewWorkerMailboxProofIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired AuthService auth;
    @Autowired FarmWorkerInvitationService invitations;
    @Autowired EmailOutboxPayloadCipher cipher;
    @Autowired PasswordResetRedisService resets;
    @MockitoBean PasswordResetDelivery delivery;
    private final List<String> issuedCapabilities = new ArrayList<>();

    @BeforeEach void fakeOnlyDelivery() {
        when(delivery.available()).thenReturn(true);
        when(delivery.send(anyString(), anyString(), any())).thenAnswer(call -> {
            issuedCapabilities.add(call.getArgument(1));
            return CompletableFuture.completedFuture(null);
        });
    }

    @AfterEach void removeOnlyOwnedCapabilities() { issuedCapabilities.forEach(resets::consumeResetToken); }

    @Test void existingAccountJoinIsDisabledByDefaultWithoutRemovingNewAccountCodeActivation() throws Exception {
        Actor owner = owner();
        mvc.perform(get("/account/worker-invitations").header("Authorization", owner.bearer()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/farms/{farm}/worker-invitations", owner.farm())
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json").content("{}"))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_membership_invitations", Integer.class)).isZero();
    }

    @Test void codeActivationDoesNotAuthorizeRecoveryThroughAnOwnerSuppliedUnprovedMailbox() throws Exception {
        String email = "unproved_" + UUID.randomUUID() + "@example.test";
        var worker = create("CODE", email);
        invitations.acceptCode(worker.at("/activationCode/code").asString(), "WorkerPrivatePass123!");
        UUID user = UUID.fromString(worker.path("userId").asString());
        assertThat(jdbc.queryForObject("SELECT enabled AND email_verified FROM users WHERE id=?", Boolean.class, user)).isTrue();
        var before = accountRow(user);
        auth.forgotPassword(new ForgotPasswordRequest(email));
        assertThat(issuedCapabilities).as("activation must not let the employer-controlled mailbox reset the shared identity").isEmpty();
        assertThat(accountRow(user)).isEqualTo(before);
    }

    @Test void codeActivationWithNoEmailStillWorksWithoutAddingAMailboxRequirement() throws Exception {
        var worker = create("CODE", null);
        invitations.acceptCode(worker.at("/activationCode/code").asString(), "WorkerPrivatePass123!");
        UUID user = UUID.fromString(worker.path("userId").asString());
        auth.forgotPassword(new ForgotPasswordRequest(worker.path("username").asString()));
        assertThat(issuedCapabilities).isEmpty();
        assertThat(jdbc.queryForObject("SELECT enabled AND email_verified FROM users WHERE id=?", Boolean.class, user)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_mailbox_proofs WHERE user_id=?", Integer.class, user)).isZero();
    }

    @Test void actualEmailActivationRecordsWorkerMailboxProofButNotOwnerRegistrationProvenance() throws Exception {
        String email = "proved_" + UUID.randomUUID() + "@example.test";
        var worker = create("EMAIL", email);
        UUID user = UUID.fromString(worker.path("userId").asString());
        byte[] secret = jdbc.queryForObject("""
                SELECT o.secret_payload FROM email_outbox o JOIN farm_worker_invitations i
                    ON i.email_key=o.idempotency_key WHERE i.user_id=? AND i.status='PENDING'
                """, byte[].class, user);
        String url = cipher.decrypt(secret).get("actionUrl");
        invitations.accept(url.substring(url.indexOf("#token=") + 7), "WorkerPrivatePass123!");
        assertThat(jdbc.queryForList("SELECT provenance FROM account_mailbox_proofs WHERE user_id=?", String.class, user))
                .containsExactly("WORKER_EMAIL");
        auth.forgotPassword(new ForgotPasswordRequest(email));
        assertThat(issuedCapabilities).hasSize(1);
        assertThat(resets.getUserIdByResetToken(issuedCapabilities.getFirst())).contains(user);
    }

    private JsonNode create(String channel, String email) throws Exception {
        Actor owner = owner();
        String username = "mailproof_" + UUID.randomUUID().toString().replace("-", "");
        var request = new HashMap<String, Object>();
        request.put("username", username); request.put("activation", channel);
        if (email != null) request.put("email", email);
        String response = mvc.perform(post("/farms/{farm}/workers", owner.farm())
                        .with(r -> { r.setRemoteAddr(owner.user().toString()); return r; })
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .contentType("application/json").content(json.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data");
    }
}
