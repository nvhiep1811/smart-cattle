package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true",
        "app.proposals.delegated.creation-enabled=true"})
class DelegatedProposalNotificationIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    // A retry must reuse the same business request, even when calls cross a wall-clock second.
    private final LocalDateTime scheduledAt = LocalDateTime.now().plusDays(5).withNano(0);
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    private JsonNode submit(Worker worker, UUID key, UUID cattle, int status) throws Exception {
        return call(as(post("/test/delegated/create"), worker.actor()).header("Idempotency-Key", key),
                Map.of("conversationId", worker.conversation(), "toolName", "care_schedule.create", "arguments",
                        Map.of("cattleId", cattle, "taskContent", "PRIVATE_INPUT_DO_NOT_NOTIFY", "priority", "NORMAL", "durationMinutes", 30,
                                "scheduledAt", scheduledAt)), status);
    }
    @Test void creationReplayNotifiesCurrentOwnerOnceWithoutPayloadAndWithoutInference() throws Exception {
        var worker = worker(); UUID cattle = cattle(), key = UUID.randomUUID();
        String id = submit(worker, key, cattle, 200).at("/data/proposalId").asString();
        submit(worker, key, cattle, 200);
        var notices = jdbc.queryForList("SELECT * FROM notifications WHERE farm_id=? AND related_resource_type='DELEGATED_PROPOSAL'", actor.farm());
        assertThat(notices).hasSize(1);
        var notice = notices.getFirst();
        assertThat(notice.get("recipient_user_id")).isEqualTo(actor.user());
        assertThat(notice.get("related_resource_id").toString()).isEqualTo(id);
        assertThat(notice.get("type")).isEqualTo("WORK");
        assertThat(notice.get("content").toString()).doesNotContain("PRIVATE_INPUT_DO_NOT_NOTIFY", worker.conversation().toString(), "9000000");
        verifyNoInteractions(planner, drafts, generator); assertThat(counter("used")).isZero();
    }
    @Test void ownerWorkPreferenceSuppressesOnlyPassiveInboxNotProposalCreation() throws Exception {
        var worker = worker(); UUID cattle = cattle();
        jdbc.update("""
                INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone)
                SELECT gen_random_uuid(),id,ARRAY['HEALTH']::text[],ARRAY['IN_APP']::text[],false,'Asia/Ho_Chi_Minh'
                FROM farm_memberships WHERE farm_id=? AND user_id=?
                """, actor.farm(), actor.user());
        submit(worker, UUID.randomUUID(), cattle, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND related_resource_type='DELEGATED_PROPOSAL'", Integer.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
    }
    @Test void inboxFailureRollsBackProposalBindingAndCreateEventTogether() throws Exception {
        var worker = worker(); UUID cattle = cattle();
        jdbc.execute("""
                CREATE FUNCTION fail_delegated_notice_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN IF NEW.related_resource_type='DELEGATED_PROPOSAL' THEN RAISE EXCEPTION 'owned inbox fixture failure'; END IF; RETURN NEW; END; $$
                """);
        jdbc.execute("CREATE TRIGGER fail_delegated_notice_fixture BEFORE INSERT ON notifications FOR EACH ROW EXECUTE FUNCTION fail_delegated_notice_fixture()");
        try {
            submit(worker, UUID.randomUUID(), cattle, 500);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?", Integer.class, actor.farm())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER fail_delegated_notice_fixture ON notifications");
            jdbc.execute("DROP FUNCTION fail_delegated_notice_fixture()");
        }
    }
}
