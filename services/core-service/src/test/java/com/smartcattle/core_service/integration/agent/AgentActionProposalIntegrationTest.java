package com.smartcattle.core_service.integration.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a2_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a2_verify",
        "spring.datasource.hikari.schema=phase3a2_verify",
        "APP_AGENT_ACTIONS_ENABLED=true"})
@AutoConfigureMockMvc
@Transactional
class AgentActionProposalIntegrationTest {
    private static final AtomicInteger IP_SEQUENCE = new AtomicInteger();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ProposalRepository proposals;
    @Autowired EntityManager entityManager;

    record Actor(String token, UUID farmId, UUID userId) { }

    private RequestPostProcessor uniqueIp() {
        return request -> { request.setRemoteAddr("198.51.100." + IP_SEQUENCE.incrementAndGet()); return request; };
    }

    private Actor owner() throws Exception {
        String name = "agentproposal_" + UUID.randomUUID().toString().replace("-", "");
        String response = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        return new Actor(data.path("token").asText(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }

    private UUID conversation(Actor actor) throws Exception {
        String response = mvc.perform(post("/agent/conversations")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }

    private String validBody(UUID cattleId) throws Exception {
        return json.writeValueAsString(Map.of("cattleId", cattleId, "taskContent", "Kiểm tra sức khỏe",
                "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(), "priority", "NORMAL", "durationMinutes", 30));
    }

    private UUID cattle(Actor actor) throws Exception {
        String response = mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", "PROPOSAL-" + UUID.randomUUID(),
                                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }

    private JsonNode propose(Actor actor, UUID conversationId, String body) throws Exception {
        String response = mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json").content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data");
    }

    @Test
    void confirmedProposalIsStillUnexecutedAndExecuteChecksRequestBoundaries() throws Exception {
        Actor owner = owner();
        Actor other = owner();
        UUID proposalId = UUID.fromString(propose(owner, conversation(owner), validBody(cattle(owner)))
                .path("proposalId").asText());

        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + owner.token()))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isConflict());
        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + other.token())
                        .header("X-Farm-Id", other.farmId()))
                .andExpect(status().isNotFound());

        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farmId(), other.userId());
        entityManager.clear();
        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + other.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isNotFound());

        String confirmed = mvc.perform(post("/agent/action-proposals/{id}/confirm", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(confirmed).path("data");
        assertThat(data.path("executionStatus").asText()).isEqualTo("NOT_EXECUTED");
        assertThat(data.path("executionResult").isMissingNode()
                || data.path("executionResult").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
    }

    @Test
    void confirmedProposalExecutesOnceAndReturnsTheStoredCareResult() throws Exception {
        Actor actor = owner();
        UUID proposalId = UUID.fromString(propose(actor, conversation(actor), validBody(cattle(actor)))
                .path("proposalId").asText());
        mvc.perform(post("/agent/action-proposals/{id}/confirm", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk());

        String first = mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode result = json.readTree(first).path("data");
        UUID careId = UUID.fromString(result.at("/executionResult/resourceId").asText());
        assertThat(result.path("executionStatus").asText()).isEqualTo("SUCCEEDED");
        assertThat(result.at("/executionResult/resourceType").asText()).isEqualTo("CARE_SCHEDULE");
        assertThat(result.at("/executionResult/executedAt").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE id=? AND farm_id=?",
                Integer.class, careId, actor.farmId())).isEqualTo(1);

        String repeated = mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(repeated).at("/data/executionResult/resourceId").asText())
                .isEqualTo(careId.toString());
        assertThat(json.readTree(repeated).at("/data/auditReference").asText())
                .isEqualTo(result.path("auditReference").asText());
        String current = mvc.perform(get("/agent/action-proposals/{id}", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(current).at("/data/executionResult/resourceId").asText())
                .isEqualTo(careId.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                Integer.class, actor.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                + "WHERE farm_id=? AND route='/care-schedules' AND command_key=?",
                Integer.class, actor.farmId(), "agent-proposal:" + proposalId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isEqualTo(1);
    }

    @Test
    void rejectedProposalAndRevokedOwnerCannotExecute() throws Exception {
        Actor actor = owner();
        UUID conversationId = conversation(actor);
        UUID cattleId = cattle(actor);
        UUID rejectedId = UUID.fromString(propose(actor, conversationId, validBody(cattleId))
                .path("proposalId").asText());
        mvc.perform(post("/agent/action-proposals/{id}/reject", rejectedId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk());
        mvc.perform(post("/agent/action-proposals/{id}/execute", rejectedId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isConflict());

        UUID confirmedId = UUID.fromString(propose(actor, conversationId, validBody(cattleId))
                .path("proposalId").asText());
        mvc.perform(post("/agent/action-proposals/{id}/confirm", confirmedId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                actor.farmId(), actor.userId());
        entityManager.clear();
        mvc.perform(post("/agent/action-proposals/{id}/execute", confirmedId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                Integer.class, actor.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?",
                String.class, confirmedId)).isEqualTo("NOT_EXECUTED");
    }

    @Test
    void assignedCareExecutionCreatesOneWorkTaskAndPublishesBothSyncChanges() throws Exception {
        Actor actor = owner();
        UUID membershipId = jdbc.queryForObject("SELECT id FROM farm_memberships "
                + "WHERE farm_id=? AND user_id=?", UUID.class, actor.farmId(), actor.userId());
        UUID cattleId = cattle(actor);
        Integer syncBefore = jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?",
                Integer.class, actor.farmId());
        String body = json.writeValueAsString(Map.of("cattleId", cattleId, "taskContent", "Kiểm tra chuồng",
                "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(), "priority", "NORMAL",
                "assignedMembershipId", membershipId, "durationMinutes", 30));
        UUID proposalId = UUID.fromString(propose(actor, conversation(actor), body)
                .path("proposalId").asText());
        mvc.perform(post("/agent/action-proposals/{id}/confirm", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk());
        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=? "
                + "AND care_schedule_id IN (SELECT id FROM care_schedules WHERE farm_id=?)",
                Integer.class, actor.farmId(), actor.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?",
                Integer.class, actor.farmId())).isEqualTo(syncBefore + 2);
    }

    @Test
    void ownerCanPreviewWithoutCreatingSchedule() throws Exception {
        Actor actor = owner();
        UUID conversationId = conversation(actor);
        UUID cattleId = cattle(actor);
        Integer workBefore = jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?",
                Integer.class, actor.farmId());
        Integer syncBefore = jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?",
                Integer.class, actor.farmId());

        String response = mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json").content(validBody(cattleId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.confirmationStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.executionStatus").value("NOT_EXECUTED"))
                .andReturn().getResponse().getContentAsString();
        UUID proposalId = UUID.fromString(json.readTree(response).at("/data/proposalId").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE id=?", Integer.class,
                proposalId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?",
                Integer.class, proposalId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class,
                actor.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Integer.class,
                actor.farmId())).isEqualTo(workBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Integer.class,
                actor.farmId())).isEqualTo(syncBefore);
    }

    @Test
    void previewUsesTheSameTrimmedContentThatCareWouldStore() throws Exception {
        Actor actor = owner();
        UUID conversationId = conversation(actor);
        UUID cattleId = cattle(actor);
        Map<String, Object> request = Map.of("cattleId", cattleId, "taskContent", "  Kiểm tra  ",
                "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(), "priority", "NORMAL", "durationMinutes", 30);
        JsonNode data = propose(actor, conversationId, json.writeValueAsString(request));
        assertThat(data.at("/proposedChanges/taskContent").asText()).isEqualTo("Kiểm tra");
        assertThat(jdbc.queryForObject("SELECT proposed_changes ->> 'taskContent' FROM agent_action_proposals "
                + "WHERE id=?", String.class, UUID.fromString(data.path("proposalId").asText())))
                .isEqualTo("Kiểm tra");
    }

    @Test
    void previewMatchesCareTrimForNonAsciiWhitespace() throws Exception {
        Actor actor = owner();
        String content = "\u2003Kiểm tra\u2003";
        JsonNode data = propose(actor, conversation(actor), json.writeValueAsString(Map.of(
                "cattleId", cattle(actor), "taskContent", content,
                "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(), "priority", "NORMAL", "durationMinutes", 30)));
        assertThat(data.at("/proposedChanges/taskContent").asText()).isEqualTo(content.trim());
    }

    @Test
    void ownerAndFarmBoundariesDoNotRevealProposal() throws Exception {
        Actor first = owner();
        Actor other = owner();
        UUID firstConversation = conversation(first);
        UUID proposalId = UUID.fromString(propose(first, firstConversation, validBody(cattle(first)))
                .path("proposalId").asText());
        mvc.perform(get("/agent/action-proposals/" + proposalId)
                        .header("Authorization", "Bearer " + other.token())
                        .header("X-Farm-Id", other.farmId()))
                .andExpect(status().isNotFound());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), first.farmId(), other.userId());
        entityManager.clear();
        mvc.perform(get("/agent/action-proposals/" + proposalId)
                        .header("Authorization", "Bearer " + other.token())
                        .header("X-Farm-Id", first.farmId()))
                .andExpect(status().isNotFound());
        for (String decision : new String[] {"confirm", "reject", "execute"}) {
            mvc.perform(post("/agent/action-proposals/" + proposalId + "/" + decision)
                            .with(uniqueIp())
                            .header("Authorization", "Bearer " + other.token())
                            .header("X-Farm-Id", first.farmId()))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(post("/agent/conversations/" + firstConversation + "/action-proposals")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + other.token())
                        .header("X-Farm-Id", first.farmId())
                        .contentType("application/json").content(validBody(cattle(first))))
                .andExpect(status().isForbidden());

        String workerConversation = mvc.perform(post("/agent/conversations")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + other.token())
                        .header("X-Farm-Id", first.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String workerConversationId = json.readTree(workerConversation).at("/data/id").asText();
        mvc.perform(post("/agent/conversations/" + workerConversationId + "/action-proposals")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + first.token())
                        .header("X-Farm-Id", first.farmId())
                        .contentType("application/json").content(validBody(cattle(first))))
                .andExpect(status().isNotFound());
    }

    @Test
    void demotedCareCreatorCannotReadOrExecuteOwnedProposal() throws Exception {
        Actor actor = owner();
        UUID proposalId = UUID.fromString(propose(actor, conversation(actor), validBody(cattle(actor)))
                .path("proposalId").asText());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                actor.farmId(), actor.userId());
        entityManager.clear();
        mvc.perform(get("/agent/action-proposals/" + proposalId)
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/confirm")
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/execute")
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isForbidden());
    }

    @Test
    void storedTargetMismatchCannotBeConfirmed() throws Exception {
        Actor actor = owner();
        UUID originalId = UUID.fromString(propose(actor, conversation(actor), validBody(cattle(actor)))
                .path("proposalId").asText());
        jdbc.execute("SAVEPOINT proposal_target_rewrite");
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action_proposals SET target_id=? WHERE id=?", UUID.randomUUID(), originalId))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("immutable");
        jdbc.execute("ROLLBACK TO SAVEPOINT proposal_target_rewrite");
        // Simulate an inconsistent pre-existing row at insertion, without disabling the V107 update guard.
        UUID proposalId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_action_proposals
                    (id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes)
                SELECT ?,conversation_id,farm_id,created_by,tool_name,target_kind,?,proposed_changes
                FROM agent_action_proposals WHERE id=?
                """, proposalId, UUID.randomUUID(), originalId);
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/confirm")
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?", String.class, proposalId))
                .isEqualTo("PENDING");
    }

    @Test
    void databaseForeignKeyRejectsConversationFromAnotherFarm() throws Exception {
        Actor first = owner();
        Actor second = owner();
        UUID conversationId = conversation(first);
        jdbc.execute("SAVEPOINT proposal_cross_farm");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO agent_action_proposals
                    (id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes)
                VALUES (?,?,?,?,'care_schedule.create','CATTLE',?,'{}'::jsonb)
                """, UUID.randomUUID(), conversationId, second.farmId(), first.userId(), UUID.randomUUID()))
                .hasMessageContaining("fk_agent_proposal_conversation");
        jdbc.execute("ROLLBACK TO SAVEPOINT proposal_cross_farm");
    }

    @Test
    void proposalAuditEventsAreNotCascadeDeleted() {
        String deleteRule = jdbc.queryForObject("""
                SELECT delete_rule FROM information_schema.referential_constraints
                WHERE constraint_schema=current_schema()
                  AND constraint_name='agent_action_proposal_events_proposal_id_fkey'
                """, String.class);
        assertThat(deleteRule).isEqualTo("NO ACTION");
    }

    @Test
    void workerAndDisabledMembershipCannotAccessActions() throws Exception {
        Actor first = owner();
        Actor worker = owner();
        UUID conversationId = conversation(first);
        UUID cattleId = cattle(first);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), first.farmId(), worker.userId());
        entityManager.clear();
        mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + worker.token())
                        .header("X-Farm-Id", first.farmId())
                        .contentType("application/json").content(validBody(cattleId)))
                .andExpect(status().isForbidden());
        UUID proposalId = UUID.fromString(propose(first, conversationId, validBody(cattleId))
                .path("proposalId").asText());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                first.farmId(), first.userId());
        entityManager.clear();
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/confirm")
                        .header("Authorization", "Bearer " + first.token())
                        .header("X-Farm-Id", first.farmId()))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, proposalId)).isEqualTo("PENDING");
    }

    @Test
    void strictInputRejectsUnknownAndMalformedFieldsWithoutPersistence() throws Exception {
        Actor actor = owner();
        UUID conversationId = conversation(actor);
        UUID cattleId = cattle(actor);
        Map<String, Object> body = new HashMap<>(Map.of("cattleId", cattleId.toString(),
                "taskContent", "Kiểm tra", "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(),
                "priority", "NORMAL", "durationMinutes", 30));
        for (String field : new String[]{"toolName", "farmId", "status", "extra"}) {
            body.put(field, "injected");
            mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                            .with(uniqueIp())
                            .header("Authorization", "Bearer " + actor.token())
                            .header("X-Farm-Id", actor.farmId())
                            .contentType("application/json").content(json.writeValueAsString(body)))
                    .andExpect(status().isBadRequest());
            body.remove(field);
        }
        body.put("cattleId", 123);
        mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?",
                Integer.class, actor.farmId())).isZero();
    }

    @Test
    void invalidScopeAssigneeAndScheduleAreRejected() throws Exception {
        Actor actor = owner();
        UUID conversationId = conversation(actor);
        UUID cattleId = cattle(actor);
        Map<String, Object> body = new HashMap<>(Map.of("cattleId", cattleId.toString(),
                "taskContent", "Kiểm tra", "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(),
                "priority", "NORMAL", "durationMinutes", 30));
        body.put("assignedMembershipId", UUID.randomUUID().toString());
        mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isNotFound());
        body.remove("assignedMembershipId");
        body.put("scheduledAt", LocalDateTime.now().minusDays(1).toString());
        mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
        body.put("scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString());
        body.put("taskContent", "x".repeat(2001));
        mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
        body.put("taskContent", "Kiểm tra");
        jdbc.update("UPDATE cattle SET status='SOLD' WHERE id=?", cattleId);
        mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?",
                Integer.class, actor.farmId())).isZero();
    }

    @Test
    void expiredProposalIsProjectedAndTransitionedOnlyOnce() throws Exception {
        Actor actor = owner();
        UUID proposalId = UUID.fromString(propose(actor, conversation(actor), validBody(cattle(actor)))
                .path("proposalId").asText());
        jdbc.update("UPDATE agent_action_proposals SET expires_at=clock_timestamp()-INTERVAL '1 second' WHERE id=?",
                proposalId);
        mvc.perform(get("/agent/action-proposals/" + proposalId)
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.confirmationStatus").value("EXPIRED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?",
                Integer.class, proposalId)).isEqualTo(1);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/agent/action-proposals/" + proposalId + "/confirm")
                            .header("Authorization", "Bearer " + actor.token())
                            .header("X-Farm-Id", actor.farmId()))
                    .andExpect(status().isConflict());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?",
                Integer.class, proposalId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, proposalId)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class,
                actor.farmId())).isZero();
    }

    @Test
    void decisionUpdateRejectsDeadlinePassedAfterInitialRead() throws Exception {
        Actor actor = owner();
        UUID proposalId = UUID.fromString(propose(actor, conversation(actor), validBody(cattle(actor)))
                .path("proposalId").asText());
        assertThat(proposals.lockOwned(actor.farmId(), actor.userId(), proposalId).expired()).isFalse();
        jdbc.update("UPDATE agent_action_proposals SET expires_at=clock_timestamp()-INTERVAL '1 second' WHERE id=?",
                proposalId);

        assertThat(proposals.trySetDecisionStatus(proposalId, "CONFIRMED_PENDING_EXECUTION")).isFalse();
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, proposalId)).isEqualTo("PENDING");
    }

    @Test
    void repeatedDecisionReturnsSameAuditEventAndNeverExecutes() throws Exception {
        Actor actor = owner();
        UUID cattleId = cattle(actor);
        UUID proposalId = UUID.fromString(propose(actor, conversation(actor), validBody(cattleId))
                .path("proposalId").asText());
        Integer workBefore = jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?",
                Integer.class, actor.farmId());
        Integer syncBefore = jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?",
                Integer.class, actor.farmId());
        String path = "/agent/action-proposals/" + proposalId;
        String first = mvc.perform(post(path + "/confirm")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.executionStatus").value("NOT_EXECUTED"))
                .andReturn().getResponse().getContentAsString();
        String second = mvc.perform(post(path + "/confirm")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(first).at("/data/auditReference").asText())
                .isEqualTo(json.readTree(second).at("/data/auditReference").asText());
        mvc.perform(post(path + "/reject")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?",
                Integer.class, proposalId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class,
                actor.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?", Integer.class,
                actor.farmId())).isEqualTo(workBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Integer.class,
                actor.farmId())).isEqualTo(syncBefore);
    }

    @Test
    void confirmationRechecksTargetAndLeavesProposalPendingOnFailure() throws Exception {
        Actor actor = owner();
        UUID cattleId = cattle(actor);
        UUID proposalId = UUID.fromString(propose(actor, conversation(actor), validBody(cattleId))
                .path("proposalId").asText());
        jdbc.update("UPDATE cattle SET status='SOLD' WHERE id=?", cattleId);
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/confirm")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, proposalId)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?",
                Integer.class, proposalId)).isEqualTo(1);
    }

    @Test
    void actionRoutesRequireJwtAndFarmHeader() throws Exception {
        Actor actor = owner();
        UUID conversationId = conversation(actor);
        mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp()).header("X-Farm-Id", actor.farmId())
                        .contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .with(uniqueIp()).header("Authorization", "Bearer " + actor.token())
                        .contentType("application/json").content(validBody(cattle(actor))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void repeatedRejectionKeepsOneDecisionEvent() throws Exception {
        Actor actor = owner();
        UUID proposalId = UUID.fromString(propose(actor, conversation(actor), validBody(cattle(actor)))
                .path("proposalId").asText());
        String route = "/agent/action-proposals/" + proposalId + "/reject";
        String first = mvc.perform(post(route).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String second = mvc.perform(post(route).header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(first).at("/data/auditReference").asText())
                .isEqualTo(json.readTree(second).at("/data/auditReference").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?",
                Integer.class, proposalId)).isEqualTo(2);
    }
}
