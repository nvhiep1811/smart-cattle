package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalNotificationPublisher;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalRepository;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalNotificationRepository;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.sql.Timestamp;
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
    @Autowired DelegatedProposalNotificationPublisher publication;
    @Autowired DelegatedProposalRepository proposals;
    @Autowired PlatformTransactionManager transactions;
    @Autowired DelegatedProposalNotificationRepository notificationAuthority;
    @Autowired ObjectMapper eventJson;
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

    private void ownerPushOnly() {
        jdbc.update("""
                INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone)
                SELECT gen_random_uuid(),id,'{WORK}','{PUSH}',false,'Asia/Ho_Chi_Minh'
                FROM farm_memberships WHERE farm_id=? AND user_id=?
                """, actor.farm(), actor.user());
    }

    @Test void pushOnlyOwnerGetsOneCanonicalRequestWithoutPrivatePayloadOrInbox() throws Exception {
        var worker = worker(); UUID cattle = cattle(), key = UUID.randomUUID(); ownerPushOnly();
        UUID id = UUID.fromString(submit(worker, key, cattle, 200).at("/data/proposalId").asString());
        submit(worker, key, cattle, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND related_resource_id=?", Integer.class, actor.farm(), id)).isZero();
        var rows = jdbc.queryForList("SELECT event_code,event_params::text FROM notification_events WHERE farm_id=? AND related_resource_id=?", actor.farm(), id);
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().get("event_code")).isEqualTo("DELEGATED_CREATED");
        assertThat(rows.getFirst().get("event_params").toString()).doesNotContain("PRIVATE_INPUT_DO_NOT_NOTIFY", cattle.toString(), "9000000");
        assertThat(jdbc.queryForList("SELECT channel FROM notification_deliveries WHERE farm_id=?", String.class, actor.farm())).containsExactly("PUSH");
    }

    @Test void withdrawnRequestQueuesItsOwnOccurrenceExactlyOnceForTheOwner() throws Exception {
        var worker = worker(); UUID cattle = cattle(); ownerPushOnly();
        UUID id = UUID.fromString(submit(worker, UUID.randomUUID(), cattle, 200).at("/data/proposalId").asString());
        call(as(post("/test/delegated/" + id + "/withdraw"), worker.actor()), null, 200);
        call(as(post("/test/delegated/" + id + "/withdraw"), worker.actor()), null, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND related_resource_id=?", Integer.class, actor.farm(), id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND event_code='DELEGATED_WITHDRAWN'", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_deliveries WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(2);
    }

    @Test void pendingProposalCannotBeAnnouncedAsSuccessfullyExecuted() throws Exception {
        var worker = worker(); UUID cattle = cattle();
        UUID id = UUID.fromString(submit(worker, UUID.randomUUID(), cattle, 200).at("/data/proposalId").asString());
        new TransactionTemplate(transactions).executeWithoutResult(s -> publication.succeeded(proposals.find(actor.farm(), id, false)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND recipient_user_id=? AND related_resource_type='DELEGATED_PROPOSAL'",
                Integer.class, actor.farm(), worker.actor().user())).isZero();
    }

    private NotificationEvent queuedCreation(UUID proposal) throws Exception {
        var row = jdbc.queryForMap("""
                SELECT * FROM notification_events WHERE farm_id=? AND related_resource_id=?
                    AND event_code='DELEGATED_CREATED' AND recipient_user_id=?
                """, actor.farm(), proposal, actor.user());
        return new NotificationEvent((UUID) row.get("farm_id"), (UUID) row.get("recipient_user_id"),
                (UUID) row.get("recipient_membership_id"), Code.valueOf(row.get("event_code").toString()),
                (UUID) row.get("related_resource_id"), row.get("occurrence_revision").toString(),
                (UUID) row.get("actor_user_id"), eventJson.readValue(row.get("event_params").toString(), new TypeReference<Map<String, Object>>() {}),
                ((Timestamp) row.get("expires_at")).toInstant());
    }

    @Test void queuedCreationRemainsAuthorizedAfterJsonPersistenceRoundTrip() throws Exception {
        var worker = worker(); UUID cattle = cattle();
        UUID proposal = UUID.fromString(submit(worker, UUID.randomUUID(), cattle, 200).at("/data/proposalId").asString());
        assertThat(notificationAuthority.isCurrent(queuedCreation(proposal))).isTrue();
    }

    @Test void queuedOwnerAlertIsInvalidatedByRequesterFarmSignOut() throws Exception {
        var worker = worker(); UUID cattle = cattle();
        UUID proposal = UUID.fromString(submit(worker, UUID.randomUUID(), cattle, 200).at("/data/proposalId").asString());
        var event = queuedCreation(proposal);
        assertThat(notificationAuthority.isCurrent(event)).isTrue();
        jdbc.update("UPDATE farm_memberships SET required_after_authentication_generation=coalesce(required_after_authentication_generation,0)+1 WHERE id=?", worker.membership());
        assertThat(notificationAuthority.isCurrent(event)).isFalse();
    }

    @Test void queuedOwnerAlertIsInvalidatedByRequesterGlobalRevocation() throws Exception {
        var worker = worker(); UUID cattle = cattle();
        UUID proposal = UUID.fromString(submit(worker, UUID.randomUUID(), cattle, 200).at("/data/proposalId").asString());
        var event = queuedCreation(proposal);
        assertThat(notificationAuthority.isCurrent(event)).isTrue();
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", worker.actor().user());
        assertThat(notificationAuthority.isCurrent(event)).isFalse();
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
