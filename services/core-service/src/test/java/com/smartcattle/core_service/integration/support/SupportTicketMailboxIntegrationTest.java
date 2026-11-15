package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Receipt eligibility is mailbox possession, not CODE activation; no delivery/provider is invoked. */
@SpringBootTest(properties = {"app.email.support-to=support@example.test",
        "app.email.public-web-origin=https://smartcattle.test"})
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupportTicketMailboxIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void activatedWorkerWithAnUnprovenMailboxCreatesTicketWithoutReceipt() throws Exception {
        Actor worker = worker(owner());
        assertThat(accountRow(worker.user()).get("email_verified")).isEqualTo(true);
        UUID ticket = create(worker, UUID.randomUUID().toString());
        assertMail(ticket, 0);
    }

    @Test void activatedWorkerWithoutEmailStillCreatesTicketAndPlatformNotice() throws Exception {
        Actor worker = worker(owner());
        jdbc.update("UPDATE users SET email=NULL WHERE id=?", worker.user());
        UUID ticket = create(worker, UUID.randomUUID().toString());
        assertMail(ticket, 0);
    }

    @Test void currentProofQueuesOneReceiptAndReplayDoesNotDuplicateTicketAuditOrMail() throws Exception {
        Actor worker = worker(owner());
        proveCurrentMailbox(worker);
        String key = UUID.randomUUID().toString();
        UUID ticket = create(worker, key);
        assertThat(create(worker, key)).isEqualTo(ticket);
        assertMail(ticket, 1);
        assertThat(jdbc.queryForObject("SELECT recipient FROM email_outbox WHERE idempotency_key=?",
                String.class, "support-ticket:" + ticket + ":receipt"))
                .isEqualTo(accountRow(worker.user()).get("email"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_tickets WHERE farm_id=?", Integer.class, worker.farm()))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_ticket_audit_logs WHERE ticket_id=? AND action='CREATE'",
                Integer.class, ticket)).isEqualTo(1);
    }

    @Test void proofForAnOldMailboxCannotAuthorizeReceiptToANewMailbox() throws Exception {
        Actor worker = worker(owner());
        proveCurrentMailbox(worker);
        jdbc.update("UPDATE users SET email=? WHERE id=?", "changed_" + UUID.randomUUID() + "@example.test", worker.user());
        assertMail(create(worker, UUID.randomUUID().toString()), 0);
    }

    private void proveCurrentMailbox(Actor worker) {
        jdbc.update("""
                INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance)
                    SELECT id,lower(btrim(email)),'WORKER_EMAIL' FROM users WHERE id=?
                """, worker.user());
    }

    private UUID create(Actor worker, String key) throws Exception {
        String response = mvc.perform(post("/support-tickets")
                        .with(request -> { request.setRemoteAddr(worker.user().toString()); return request; })
                        .header("Authorization", worker.bearer()).header("X-Farm-Id", worker.farm())
                        .header("Idempotency-Key", key).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("title", "Receipt regression", "content", "Private support body",
                                "category", "TECHNICAL", "priority", "NORMAL"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asString());
    }

    private void assertMail(UUID ticket, int receipts) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?",
                Integer.class, "support-ticket:" + ticket + ":receipt")).isEqualTo(receipts);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?",
                Integer.class, "support-ticket:" + ticket + ":platform")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_tickets WHERE id=?", Integer.class, ticket)).isEqualTo(1);
    }
}
