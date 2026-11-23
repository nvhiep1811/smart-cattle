package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Real row-lock contention and committed authority changes; only Vision/storage are fixture ports. */
@SpringBootTest(properties = "app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisMediaRevocationIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String LOCATION = """
            {"side":"LEFT","region":"FLANK","x":0.3214,"y":0.6546}
            """;

    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @ParameterizedTest
    @ValueSource(strings = {"membership", "user", "farm", "role", "token", "membership-session"})
    void authorityRevokedWhileWaitingForDiagnosisLockCannotLocate(String kind) throws Exception {
        UUID id = UUID.fromString(preview(key()).path("id").asString());
        save(id);
        if (kind.equals("role")) {
            // The old owner privilege, not authorship, initially allows editing this scan.
            Actor creator = owner();
            jdbc.update("UPDATE diagnosis_records SET created_by=? WHERE id=?", creator.user(), id);
        }
        var executor = Executors.newSingleThreadExecutor();
        try {
            var result = new TransactionTemplate(transactions).execute(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                // A farm revoker follows farm-before-domain lock order, including after the fix.
                if (kind.equals("farm")) jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, actor.farm());
                jdbc.queryForObject("SELECT id FROM diagnosis_records WHERE farm_id=? AND id=? FOR UPDATE",
                        UUID.class, actor.farm(), id);
                var pending = executor.submit(() -> mvc.perform(as(put("/diagnoses/{id}/location", id), actor)
                        .contentType("application/json").content(LOCATION)).andReturn().getResponse());
                await().atMost(Duration.ofSeconds(10)).until(() -> {
                    return Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                        SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                            AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid)))
                        """, Boolean.class, blocker));
                });
                // Commit the revocation with the row-lock release. The waiting request has already authorized.
                switch (kind) {
                    case "membership" -> jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                            actor.farm(), actor.user());
                    case "user" -> jdbc.update("UPDATE users SET enabled=false WHERE id=?", actor.user());
                    case "farm" -> jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", actor.farm());
                    case "role" -> jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                            actor.farm(), actor.user());
                    case "token" -> jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", actor.user());
                    case "membership-session" -> jdbc.update("""
                            UPDATE farm_memberships m SET required_after_authentication_generation=u.authentication_generation
                            FROM users u WHERE m.farm_id=? AND m.user_id=? AND u.id=m.user_id
                            """, actor.farm(), actor.user());
                    default -> throw new IllegalArgumentException("Unknown revocation fixture");
                }
                return pending;
            });
            var response = result.get(15, TimeUnit.SECONDS);
            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(jdbc.queryForObject("""
                    SELECT body_side IS NULL AND body_region IS NULL AND body_x IS NULL AND body_y IS NULL
                        AND located_by IS NULL AND located_at IS NULL
                    FROM diagnosis_records WHERE farm_id=? AND id=?
                    """, Boolean.class, actor.farm(), id)).isTrue();
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void currentOwnerAndScanAuthorCanLocateButAnotherWorkerCannot() throws Exception {
        UUID id = UUID.fromString(preview(key()).path("id").asString());
        save(id);
        Actor another = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), actor.farm(), another.user());
        var worker = new Actor(another.user(), actor.farm(), another.bearer());
        assertThat(mvc.perform(as(put("/diagnoses/{id}/location", id), worker)
                .contentType("application/json").content(LOCATION)).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(as(put("/diagnoses/{id}/location", UUID.randomUUID()), actor)
                .contentType("application/json").content(LOCATION)).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(as(put("/diagnoses/{id}/location", id), actor)
                .contentType("application/json").content(LOCATION)).andReturn().getResponse().getStatus()).isEqualTo(200);
        jdbc.update("UPDATE diagnosis_records SET created_by=? WHERE id=?", worker.user(), id);
        assertThat(mvc.perform(as(put("/diagnoses/{id}/location", id), worker)
                .contentType("application/json").content(LOCATION)).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT located_by FROM diagnosis_records WHERE id=?", UUID.class, id))
                .isEqualTo(worker.user());
        assertThat(jdbc.queryForObject("SELECT body_x::text||','||body_y::text FROM diagnosis_records WHERE id=?", String.class, id))
                .isEqualTo("0.321,0.655");
    }
}
