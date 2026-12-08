package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.platform.audit.PlatformAuditService;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.nullValue;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformAuditIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired EntityManager entities;
    @Autowired PlatformAuditService service;

    private User actor(boolean admin) {
        String name = "platform_audit_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private UUID farm() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", id, "Platform audit fixture");
        return id;
    }

    private UUID farmEvent(UUID farmId, User actor, String timestamp) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_status_audit_logs
                    (id,farm_id,actor_id,from_status,to_status,from_version,to_version,reason,created_at)
                VALUES (?,?,?,'ACTIVE','SUSPENDED',0,1,'Private reason',?::timestamptz)
                """, id, farmId, actor.getId(), timestamp);
        return id;
    }

    private UUID planEvent(User actor, String timestamp) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plan_audit_logs(id,plan_id,actor_id,action,detail,created_at)
                VALUES (?,'00000000-0000-0000-0000-000000000001',?,'CHANGE_STATUS',
                        '{"internal":"must not leak"}'::jsonb,?::timestamptz)
                """, id, actor.getId(), timestamp);
        return id;
    }

    private UUID paidPlan() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price) VALUES (?,?,?,1000)",
                id, "AUDIT-" + id, "Audit fixture plan");
        return id;
    }

    private UUID order(UUID farmId, User actor, UUID planId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                    operation,offer,status,created_at,expires_at)
                VALUES (?,?,?,?,?,0,'CHANGE','{}'::jsonb,'PREPARED',
                    '2026-01-01T00:00:00Z'::timestamptz,'2026-01-10T00:00:00Z'::timestamptz)
                """, id, farmId, actor.getId(), UUID.randomUUID().toString(), planId);
        return id;
    }

    private UUID paymentEvent(UUID orderId, String state, String receivedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_payment_events(id,provider_channel,event_hash,provider_order_code,
                    payment_link_id,provider_reference,amount,currency,provider_code,provider_success,
                    received_at,state,subscription_order_id)
                VALUES (?,'payos-default',?,123456,?,?,1000,'VND','00',true,?::timestamptz,?,?)
                """, id, id.toString().replace("-", "") + "a".repeat(32),
                "link-" + id, "ref-" + id, receivedAt, state, orderId);
        return id;
    }

    @Test void projectsPaymentAndSubscriptionMilestonesWithoutPrivatePayloads() throws Exception {
        User admin = actor(true);
        User owner = actor(false);
        UUID farmId = farm();
        UUID planId = paidPlan();
        UUID orderId = order(farmId, owner, planId);
        UUID eventId = paymentEvent(orderId, "APPLIED", "2026-01-02T00:00:00Z");
        UUID settlementId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_payment_settlements(id,subscription_order_id,payment_event_id,farm_id,
                    status,expected_amount,paid_amount,currency,created_at,applied_at)
                VALUES (?,?,?,?,'APPLIED',1000,1000,'VND',
                    '2026-01-02T00:00:00Z'::timestamptz,'2026-01-03T00:00:00Z'::timestamptz)
                """, settlementId, orderId, eventId, farmId);
        UUID changeId = UUID.randomUUID();
        UUID cancellationId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO retired_subscription_lifecycle_audit(id,source,actor_id,action,created_at)
                VALUES (?,'SUBSCRIPTION_CHANGE',null,'CHANGE_SCHEDULED','2026-01-04T00:00:00Z'),
                       (?,'SUBSCRIPTION_CHANGE_APPLIED',null,'CHANGE_APPLIED','2026-01-05T00:00:00Z'),
                       (?,'SUBSCRIPTION_CANCELLATION',?,'CANCELLATION_REQUESTED','2026-01-06T00:00:00Z'),
                       (?,'SUBSCRIPTION_CANCELLATION_RESOLVED',null,'CANCELLATION_APPLIED','2026-01-07T00:00:00Z')
                """, changeId, changeId, cancellationId, owner.getId(), cancellationId);
        UUID ownerTerm = UUID.randomUUID();
        UUID ownerChange = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,
                                             expires_at,policy_snapshot,policy_revision)
                VALUES (?,?,?,50,1000,'2026-01-03T00:00:00Z','2027-01-03T00:00:00Z',
                        '{"schemaVersion":3,"capabilities":[],"limits":{"activeCattle":50,"workerSeats":3,
                         "aiAgentMonthly":0,"aiVisionMonthly":0,"farms":1}}'::jsonb,1)
                """, ownerTerm, owner.getId(), planId);
        jdbc.update("""
                INSERT INTO owner_plan_scheduled_changes(id,basis_term_id,target_plan_id,herd_size,created_at)
                VALUES (?,?,?,25,'2026-01-08T00:00:00Z')
                """, ownerChange, ownerTerm, planId);

        String token = "Bearer " + tokens.generateToken(admin);
        mvc.perform(get("/admin/audit-logs").param("actorId", owner.getId().toString())
                        .header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.page.totalElements").value(3))
                .andExpect(jsonPath("$.data.items[0].source").value("SUBSCRIPTION_CHANGE"))
                .andExpect(jsonPath("$.data.items[0].targetId").value(ownerChange.toString()))
                .andExpect(jsonPath("$.data.items[0].actorId").value(owner.getId().toString()))
                .andExpect(jsonPath("$.data.items[0]", aMapWithSize(6)))
                .andExpect(jsonPath("$.data.items[1].source").value("SUBSCRIPTION_CANCELLATION"))
                .andExpect(jsonPath("$.data.items[2].source").value("SUBSCRIPTION_ORDER"));
        mvc.perform(get("/admin/audit-logs").param("source", "PAYMENT_EVENT")
                        .param("targetId", eventId.toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0]", aMapWithSize(6)))
                .andExpect(jsonPath("$.data.items[0].action").value("WEBHOOK_RECEIVED"))
                .andExpect(jsonPath("$.data.items[0].actorId").value(nullValue()));
        mvc.perform(get("/admin/audit-logs").param("source", "PAYMENT_APPLIED")
                        .param("targetId", orderId.toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(settlementId.toString()))
                .andExpect(jsonPath("$.data.items[0].actorId").value(nullValue()));
        mvc.perform(get("/admin/audit-logs").param("source", "SUBSCRIPTION_CHANGE")
                        .param("targetId", changeId.toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].action").value("CHANGE_SCHEDULED"))
                .andExpect(jsonPath("$.data.items[0].actorId").value(nullValue()));
        mvc.perform(get("/admin/audit-logs").param("source", "SUBSCRIPTION_CHANGE_APPLIED")
                        .param("targetId", changeId.toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].action").value("CHANGE_APPLIED"))
                .andExpect(jsonPath("$.data.items[0].actorId").value(nullValue()));
        mvc.perform(get("/admin/audit-logs").param("source", "SUBSCRIPTION_CANCELLATION_RESOLVED")
                        .param("targetId", cancellationId.toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].action").value("CANCELLATION_APPLIED"))
                .andExpect(jsonPath("$.data.items[0].actorId").value(nullValue()));
    }

    @Test void unmatchedPaymentHasNoInventedActorAndNoProviderIdentifiers() throws Exception {
        User admin = actor(true);
        UUID eventId = paymentEvent(null, "UNMATCHED", "2026-01-02T00:00:00Z");
        mvc.perform(get("/admin/audit-logs").param("source", "PAYMENT_EVENT")
                        .param("targetId", eventId.toString())
                        .header("Authorization", "Bearer " + tokens.generateToken(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0]", aMapWithSize(6)))
                .andExpect(jsonPath("$.data.items[0].actorId").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].action").value("WEBHOOK_RECEIVED"));
    }

    @Test void agentProposalEventsExposeOnlyActorActionAndProposalId() throws Exception {
        User admin = actor(true);
        User owner = actor(false);
        UUID farmId = farm();
        UUID conversationId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)",
                conversationId, farmId, owner.getId());
        jdbc.update("""
                INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,
                    target_id,proposed_changes)
                VALUES (?,?,?,?,'care_schedule.create','CATTLE',?,'{"private":"farm details"}'::jsonb)
                """, proposalId, conversationId, farmId, owner.getId(), UUID.randomUUID());
        jdbc.update("""
                INSERT INTO agent_action_proposal_events(id,proposal_id,actor_id,event_type,failure_code,created_at)
                VALUES (?,?,?,'EXEC_FAIL','CONFLICT','2026-01-09T00:00:00Z'::timestamptz)
                """, eventId, proposalId, owner.getId());
        jdbc.update("""
                INSERT INTO agent_action_proposal_events(id,proposal_id,actor_id,event_type,created_at)
                VALUES (?,?,?,'EXPIRE','2026-01-10T00:00:00Z'::timestamptz)
                """, UUID.randomUUID(), proposalId, owner.getId());
        jdbc.update("""
                INSERT INTO agent_action_proposal_events(id,proposal_id,actor_id,event_type,created_at)
                VALUES (?,?,?,'EXEC_EXPIRE','2026-01-11T00:00:00Z'::timestamptz)
                """, UUID.randomUUID(), proposalId, owner.getId());
        mvc.perform(get("/admin/audit-logs").param("source", "AGENT_ACTION")
                        .param("targetId", proposalId.toString())
                        .header("Authorization", "Bearer " + tokens.generateToken(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[0]", aMapWithSize(6)))
                .andExpect(jsonPath("$.data.items[0].action").value("EXEC_EXPIRE"))
                .andExpect(jsonPath("$.data.items[0].actorId").value(nullValue()))
                .andExpect(jsonPath("$.data.items[1].action").value("EXPIRE"))
                .andExpect(jsonPath("$.data.items[1].actorId").value(nullValue()))
                .andExpect(jsonPath("$.data.items[2].id").value(eventId.toString()))
                .andExpect(jsonPath("$.data.items[2].targetId").value(proposalId.toString()))
                .andExpect(jsonPath("$.data.items[2].actorId").value(owner.getId().toString()))
                .andExpect(jsonPath("$.data.items[2].action").value("EXEC_FAIL"));
        mvc.perform(get("/admin/audit-logs").param("source", "AGENT_ACTION")
                        .param("targetId", proposalId.toString())
                        .param("actorId", owner.getId().toString())
                        .header("Authorization", "Bearer " + tokens.generateToken(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].action").value("EXEC_FAIL"));
    }

    @Test void mergesKnownSourcesWithOnlySafeMetadataAndNewestFirst() throws Exception {
        User admin = actor(true);
        UUID farmId = farm();
        UUID older = farmEvent(farmId, admin, "2026-01-01T00:00:00Z");
        UUID newer = planEvent(admin, "2026-01-02T00:00:00Z");
        mvc.perform(get("/admin/audit-logs").param("actorId", admin.getId().toString())
                        .header("Authorization", "Bearer " + tokens.generateToken(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0]", aMapWithSize(6)))
                .andExpect(jsonPath("$.data.items[0].id").value(newer.toString()))
                .andExpect(jsonPath("$.data.items[0].source").value("SERVICE_PLAN"))
                .andExpect(jsonPath("$.data.items[0].targetId").value("00000000-0000-0000-0000-000000000001"))
                .andExpect(jsonPath("$.data.items[0].actorId").value(admin.getId().toString()))
                .andExpect(jsonPath("$.data.items[0].action").value("CHANGE_STATUS"))
                .andExpect(jsonPath("$.data.items[0].createdAt").value("2026-01-02T00:00:00Z"))
                .andExpect(jsonPath("$.data.items[1].id").value(older.toString()))
                .andExpect(jsonPath("$.data.items[1].source").value("FARM_STATUS"))
                .andExpect(jsonPath("$.data.items[1].targetId").value(farmId.toString()))
                .andExpect(jsonPath("$.data.items[1].reason").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].detail").doesNotExist())
                .andExpect(jsonPath("$.data.page.totalElements").value(2));
    }

    @Test void filtersSourceTargetAndActorTogetherWithoutLeakingOtherEvents() throws Exception {
        User admin = actor(true);
        UUID farmId = farm();
        UUID expected = farmEvent(farmId, admin, "2026-01-01T00:00:00Z");
        farmEvent(farm(), actor(false), "2026-01-01T00:00:00Z");
        planEvent(admin, "2026-01-01T00:00:00Z");
        String token = "Bearer " + tokens.generateToken(admin);
        mvc.perform(get("/admin/audit-logs").param("source", "FARM_STATUS").param("targetId", farmId.toString())
                        .param("actorId", admin.getId().toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(expected.toString()))
                .andExpect(jsonPath("$.data.page.totalElements").value(1));
        mvc.perform(get("/admin/audit-logs").param("targetId", UUID.randomUUID().toString()).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0));
    }

    @Test void equalTimestampsHaveStablePagesAndOutOfRangePagesRetainTotals() throws Exception {
        User admin = actor(true);
        UUID first = farmEvent(farm(), admin, "2026-01-01T00:00:00Z");
        UUID second = planEvent(admin, "2026-01-01T00:00:00Z");
        String token = "Bearer " + tokens.generateToken(admin);
        // Timestamp ties sort by source ASC before UUID, hence FARM_STATUS precedes SERVICE_PLAN.
        for (int page = 0; page < 2; page++) {
            mvc.perform(get("/admin/audit-logs").param("actorId", admin.getId().toString())
                            .param("page", Integer.toString(page)).param("size", "1").header("Authorization", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items[0].id").value((page == 0 ? first : second).toString()))
                    .andExpect(jsonPath("$.data.page.totalElements").value(2))
                    .andExpect(jsonPath("$.data.page.totalPages").value(2));
        }
        mvc.perform(get("/admin/audit-logs").param("actorId", admin.getId().toString())
                        .param("page", "2147483647").param("size", "50").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.page.totalElements").value(2));
    }

    @Test void rejectsInvalidFiltersAndDefaultsToBoundedPage() throws Exception {
        String token = "Bearer " + tokens.generateToken(actor(true));
        for (String[] input : new String[][]{{"size", "0"}, {"size", "51"}, {"page", "-1"},
                {"source", "UNKNOWN"}, {"actorId", "invalid"}, {"targetId", "invalid"}}) {
            mvc.perform(get("/admin/audit-logs").param(input[0], input[1]).header("Authorization", token))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        mvc.perform(get("/admin/audit-logs").header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.page").value(0)).andExpect(jsonPath("$.data.page.size").value(20));
    }

    @Test void rejectsGuestsMembersAndRevokedAdmins() throws Exception {
        mvc.perform(get("/admin/audit-logs")).andExpect(status().isUnauthorized());
        UUID farm = farm();
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            User member = actor(false);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                    UUID.randomUUID(), farm, member.getId(), role);
            mvc.perform(get("/admin/audit-logs").header("Authorization", "Bearer " + tokens.generateToken(member)))
                    .andExpect(status().isForbidden());
        }
        User admin = actor(true);
        String token = "Bearer " + tokens.generateToken(admin);
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
        entities.clear();
        mvc.perform(get("/admin/audit-logs").header("Authorization", token)).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "FARM_OWNER")
    void serviceRejectsMemberBeforeReadingPlatformEvents() {
        assertThatThrownBy(() -> service.list(null, null, null, 0, 20)).isInstanceOf(AccessDeniedException.class);
    }
}
