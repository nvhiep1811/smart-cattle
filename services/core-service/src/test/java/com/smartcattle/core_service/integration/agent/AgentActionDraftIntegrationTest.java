package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a3b_draft_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a3b_draft_verify",
        "spring.datasource.hikari.schema=phase3a3b_draft_verify",
        "APP_AGENT_ACTIONS_ENABLED=true"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentActionDraftIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private static final AtomicInteger IP = new AtomicInteger();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) AgentActionDraftPlanner planner;

    record Actor(String token, UUID farmId, UUID userId) { }

    @Test
    void ownerGrowthDraftConfirmExecutePreservesExactWeightAndReplaysOnce() throws Exception {
        boolean asWorker = false; // workers cannot write growth records through the agent (see workersCannotDraft...)
        // Catches decimal rounding, premature writes, or a replay dispatching the domain command twice.
        Actor owner = owner();
        Actor actor = asWorker ? worker(owner) : owner;
        UUID conversation = conversation(actor);
        UUID cattleId = cattle(owner, "GROWTH-" + UUID.randomUUID());
        CattleEffects before = cattleEffects(owner, cattleId);
        Map<String, Object> payload = asWorker
                ? Map.of("cattleId", cattleId, "measuredAt", "2026-02-10T09:00:00",
                        "weightKg", new BigDecimal("234.567"))
                : Map.of("cattleId", cattleId, "measuredAt", "2026-02-10T09:00:00",
                        "weightKg", new BigDecimal("234.567"), "note", "cân buổi sáng");
        String prompt = "Ghi nhận cân bò " + cattleId + " lúc 2026-02-10 09:00 khối lượng 234.567 kg"
                + (asWorker ? "" : ", ghi chú cân buổi sáng");

        JsonNode preview = cattlePreview(actor, conversation, "growth_record.create", payload, prompt);
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(preview.at("/proposal/proposedChanges/weightKg").decimalValue())
                .isEqualByComparingTo("234.567");
        JsonNode stored = json.readTree(jdbc.queryForObject(
                "SELECT proposed_changes::text FROM agent_action_proposals WHERE id=?", String.class, proposalId));
        // Optional note may be omitted or normalized to null, but server basis is never a command field.
        assertThat(stored.size()).isBetween(3, 4);
        assertThat(stored.has("executionBasis")).isFalse();
        assertThat(stored.has("movementCount")).isFalse();
        assertThat(stored.path("weightKg").decimalValue()).isEqualByComparingTo("234.567");
        JsonNode basis = cattleBasis(proposalId);
        assertThat(basis.path("cattleId").asText()).isEqualTo(cattleId.toString());
        assertThat(cattleEffects(owner, cattleId)).isEqualTo(before);

        assertThat(action(actor, proposalId, "confirm").at("/data/confirmationStatus").asText())
                .isEqualTo("CONFIRMED_PENDING_EXECUTION");
        assertThat(cattleEffects(owner, cattleId)).isEqualTo(before);
        assertThat(cattleBasis(proposalId)).isEqualTo(basis);

        JsonNode executed = action(actor, proposalId, "execute").path("data");
        UUID recordId = UUID.fromString(executed.at("/executionResult/resourceId").asText());
        assertThat(executed.path("executionStatus").asText()).isEqualTo("SUCCEEDED");
        assertThat(executed.at("/executionResult/resourceType").asText()).isEqualTo("GROWTH_RECORD");
        JsonNode replay = action(actor, proposalId, "execute").path("data");
        assertThat(replay.path("executionResult")).isEqualTo(executed.path("executionResult"));
        assertThat(replay.path("auditReference")).isEqualTo(executed.path("auditReference"));
        assertThat(executed.path("auditReference").asText()).isEqualTo(jdbc.queryForObject(
                "SELECT id::text FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='EXEC_OK'",
                String.class, proposalId));
        assertThat(jdbc.queryForObject("SELECT weight_kg FROM growth_records WHERE id=? AND cattle_id=?",
                BigDecimal.class, recordId, cattleId)).isEqualByComparingTo("234.567");
        assertThat(jdbc.queryForObject("SELECT measured_at FROM growth_records WHERE id=?",
                LocalDateTime.class, recordId)).isEqualTo(LocalDateTime.parse("2026-02-10T09:00:00"));
        assertThat(jdbc.queryForObject("SELECT note FROM growth_records WHERE id=?", String.class, recordId))
                .isEqualTo(asWorker ? null : "cân buổi sáng");
        assertThat(jdbc.queryForObject("SELECT created_by FROM growth_records WHERE id=?", UUID.class, recordId))
                .isEqualTo(actor.userId());
        assertThat(cattleEffects(owner, cattleId).growth()).isEqualTo(1);
        assertThat(cattleEffects(owner, cattleId).movements()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_audit_logs WHERE farm_id=? AND cattle_id=? "
                + "AND actor_id=? AND action='GROWTH'", Integer.class, owner.farmId(), cattleId, actor.userId())).isEqualTo(1);
        assertSingleCattleExecution(actor, cattleId, proposalId, before,
                "/cattle/" + cattleId + "/growth-records", "GROWTH_RECORD", recordId);
        assertThat(new BigDecimal(jdbc.queryForObject("SELECT payload->>'weightKg' FROM sync_change_logs "
                + "WHERE farm_id=? AND entity_type='GROWTH_RECORD' AND entity_id=?",
                String.class, owner.farmId(), recordId))).isEqualByComparingTo("234.567");
        assertThat(cattleBasis(proposalId)).isEqualTo(basis);
    }

    @Test
    void ownerMovementDraftConfirmExecuteReplaysOnceWithoutPrematureMutation() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "MOVE-" + UUID.randomUUID());
        UUID fromBarn = cattleBarn(owner);
        UUID toBarn = cattleBarn(owner);
        moveCattle(owner, cattleId, fromBarn);
        CattleEffects before = cattleEffects(owner, cattleId);

        JsonNode preview = cattlePreview(owner, conversation, "cattle_movement.create",
                movementPayload(cattleId, toBarn), movementPrompt(cattleId, toBarn));
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        JsonNode basis = cattleBasis(proposalId);
        assertThat(basis.path("fromBarnId").asText()).isEqualTo(fromBarn.toString());
        assertThat(basis.path("movementCount").asLong()).isEqualTo(1);
        JsonNode stored = json.readTree(jdbc.queryForObject(
                "SELECT proposed_changes::text FROM agent_action_proposals WHERE id=?", String.class, proposalId));
        assertThat(stored.size()).isEqualTo(4);
        assertThat(stored.has("fromBarnId")).isFalse();
        assertThat(stored.has("movementCount")).isFalse();
        assertThat(cattleEffects(owner, cattleId)).isEqualTo(before);
        action(owner, proposalId, "confirm");
        assertThat(cattleEffects(owner, cattleId)).isEqualTo(before);
        assertThat(cattleBasis(proposalId)).isEqualTo(basis);

        JsonNode executed = action(owner, proposalId, "execute").path("data");
        UUID movementId = UUID.fromString(executed.at("/executionResult/resourceId").asText());
        assertThat(executed.path("executionStatus").asText()).isEqualTo("SUCCEEDED");
        assertThat(executed.at("/executionResult/resourceType").asText()).isEqualTo("CATTLE_MOVEMENT");
        JsonNode replay = action(owner, proposalId, "execute").path("data");
        assertThat(replay.path("executionResult")).isEqualTo(executed.path("executionResult"));
        assertThat(replay.path("auditReference")).isEqualTo(executed.path("auditReference"));
        assertThat(executed.path("auditReference").asText()).isEqualTo(jdbc.queryForObject(
                "SELECT id::text FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='EXEC_OK'",
                String.class, proposalId));
        assertThat(jdbc.queryForObject("SELECT barn_id FROM cattle WHERE id=?", UUID.class, cattleId)).isEqualTo(toBarn);
        assertThat(jdbc.queryForObject("SELECT from_barn_id FROM cattle_movement_records WHERE id=?",
                UUID.class, movementId)).isEqualTo(fromBarn);
        assertThat(jdbc.queryForObject("SELECT to_barn_id FROM cattle_movement_records WHERE id=?",
                UUID.class, movementId)).isEqualTo(toBarn);
        assertThat(jdbc.queryForObject("SELECT moved_at FROM cattle_movement_records WHERE id=?",
                LocalDateTime.class, movementId)).isEqualTo(LocalDateTime.parse("2026-02-10T09:00:00"));
        assertThat(jdbc.queryForObject("SELECT reason FROM cattle_movement_records WHERE id=?",
                String.class, movementId)).isEqualTo("phân đàn");
        assertThat(jdbc.queryForObject("SELECT created_by FROM cattle_movement_records WHERE id=?",
                UUID.class, movementId)).isEqualTo(owner.userId());
        assertThat(cattleEffects(owner, cattleId).movements()).isEqualTo(2);
        assertThat(cattleEffects(owner, cattleId).growth()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_audit_logs WHERE farm_id=? AND cattle_id=? "
                + "AND actor_id=? AND action='MOVEMENT'", Integer.class, owner.farmId(), cattleId, owner.userId())).isEqualTo(2);
        assertSingleCattleExecution(owner, cattleId, proposalId, before,
                "/cattle/" + cattleId + "/movements", "CATTLE", cattleId);
        assertThat(cattleBasis(proposalId)).isEqualTo(basis);
    }

    @Test
    void movementRoundTripWithUnchangedTimestampsRejectsStaleBasisWithoutRebasing() throws Exception {
        // Returning to A is not the original state: movementCount must catch what timestamps cannot.
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "STALE-MOVE-" + UUID.randomUUID());
        UUID barnA = cattleBarn(owner);
        UUID barnB = cattleBarn(owner);
        UUID destination = cattleBarn(owner);
        moveCattle(owner, cattleId, barnA);
        Timestamp originalUpdatedAt = jdbc.queryForObject("SELECT updated_at FROM cattle WHERE id=?",
                Timestamp.class, cattleId);
        UUID proposalId = UUID.fromString(cattlePreview(owner, conversation, "cattle_movement.create",
                movementPayload(cattleId, destination), movementPrompt(cattleId, destination))
                .at("/proposal/proposalId").asText());
        JsonNode originalBasis = cattleBasis(proposalId);
        assertThat(originalBasis.path("fromBarnId").asText()).isEqualTo(barnA.toString());
        assertThat(originalBasis.path("movementCount").asLong()).isEqualTo(1);
        action(owner, proposalId, "confirm");

        moveCattle(owner, cattleId, barnB);
        moveCattle(owner, cattleId, barnA);
        // Isolate the count guard even from implementations that compare cattle.updated_at.
        jdbc.update("UPDATE cattle SET updated_at=? WHERE id=?", originalUpdatedAt, cattleId);
        entityManager.clear();
        assertThat(jdbc.queryForObject("SELECT barn_id FROM cattle WHERE id=?", UUID.class, cattleId)).isEqualTo(barnA);
        assertThat(jdbc.queryForObject("SELECT max(moved_at) FROM cattle_movement_records WHERE cattle_id=?",
                LocalDateTime.class, cattleId)).isEqualTo(LocalDateTime.parse("2026-02-09T08:00:00"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_movement_records WHERE cattle_id=?",
                Integer.class, cattleId)).isEqualTo(3);
        CattleEffects afterRoundTrip = cattleEffects(owner, cattleId);

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                            .header("Authorization", "Bearer " + owner.token())
                            .header("X-Farm-Id", owner.farmId()))
                    .andExpect(status().isConflict());
            assertThat(cattleEffects(owner, cattleId)).isEqualTo(afterRoundTrip);
            assertThat(cattleBasis(proposalId)).isEqualTo(originalBasis);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND command_key=?",
                Integer.class, owner.farmId(), "agent-proposal:" + proposalId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isZero();
        assertThat(jdbc.queryForObject("SELECT result_resource_id FROM agent_action_proposals WHERE id=?",
                UUID.class, proposalId)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"growth_record.create", "cattle_movement.create"})
    void cattleExecutionRechecksCurrentMembershipAndRole(String tool) throws Exception {
        Actor owner = owner();
        boolean movement = "cattle_movement.create".equals(tool);
        Actor actor = owner;
        UUID conversation = conversation(actor);
        UUID cattleId = cattle(owner, "ROLE-" + UUID.randomUUID());
        UUID barn = cattleBarn(owner);
        UUID proposalId = UUID.fromString(cattlePreview(actor, conversation, tool,
                movement ? movementPayload(cattleId, barn) : Map.of("cattleId", cattleId,
                        "measuredAt", "2026-02-10T09:00:00", "weightKg", new BigDecimal("234.567")),
                movement ? movementPrompt(cattleId, barn)
                        : "Ghi nhận cân bò " + cattleId + " lúc 2026-02-10 09:00 khối lượng 234.567 kg")
                .at("/proposal/proposalId").asText());
        action(actor, proposalId, "confirm");
        JsonNode basis = cattleBasis(proposalId);
        CattleEffects before = cattleEffects(owner, cattleId);
        if (movement) {
            jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                    owner.farmId(), actor.userId());
        } else {
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                    owner.farmId(), actor.userId());
        }
        entityManager.clear();
        for (String operation : List.of("confirm", "execute")) {
            mvc.perform(post("/agent/action-proposals/{id}/{operation}", proposalId, operation)
                            .header("Authorization", "Bearer " + actor.token())
                            .header("X-Farm-Id", owner.farmId()))
                    .andExpect(status().isForbidden());
        }
        assertThat(cattleEffects(owner, cattleId)).isEqualTo(before);
        assertThat(cattleBasis(proposalId)).isEqualTo(basis);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isZero();
    }

    @Test
    void workerMovementDraftCannotCreateSelfOrOwnerProposal() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        UUID cattleId = cattle(owner, "WORKER-MOVE-" + UUID.randomUUID());
        UUID barn = cattleBarn(owner);
        CattleEffects before = cattleEffects(owner, cattleId);
        planCattleCommand("cattle_movement.create", movementPayload(cattleId, barn));

        assertCattleDraftClosed(worker, conversation, movementPrompt(cattleId, barn));
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(cattleEffects(owner, cattleId)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"growthForeignCattle", "movementForeignCattle", "movementForeignBarn"})
    void cattleDraftRejectsForeignCattleAndBarnWithoutMutation(String scenario) throws Exception {
        Actor owner = owner();
        Actor other = owner();
        UUID conversation = conversation(owner);
        UUID localCattle = cattle(owner, "LOCAL-" + UUID.randomUUID());
        UUID foreignCattle = cattle(other, "FOREIGN-" + UUID.randomUUID());
        UUID localBarn = cattleBarn(owner);
        UUID foreignBarn = cattleBarn(other);
        CattleEffects localBefore = cattleEffects(owner, localCattle);
        CattleEffects foreignBefore = cattleEffects(other, foreignCattle);
        UUID targetCattle = "movementForeignBarn".equals(scenario) ? localCattle : foreignCattle;
        UUID targetBarn = "movementForeignBarn".equals(scenario) ? foreignBarn : localBarn;
        String prompt;
        if ("growthForeignCattle".equals(scenario)) {
            planCattleCommand("growth_record.create", Map.of("cattleId", targetCattle,
                    "measuredAt", "2026-02-10T09:00:00", "weightKg", new BigDecimal("234.567")));
            prompt = "Ghi nhận cân bò " + targetCattle + " lúc 2026-02-10 09:00 khối lượng 234.567 kg";
        } else {
            planCattleCommand("cattle_movement.create", movementPayload(targetCattle, targetBarn));
            prompt = movementPrompt(targetCattle, targetBarn);
        }

        assertCattleDraftClosed(owner, conversation, prompt);
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(cattleEffects(owner, localCattle)).isEqualTo(localBefore);
        assertThat(cattleEffects(other, foreignCattle)).isEqualTo(foreignBefore);
    }

    @ParameterizedTest
    @ValueSource(strings = {"growthMissingCattle", "growthMissingTime", "growthMissingWeight", "growthInventedNote",
            "movementMissingCattle", "movementMissingBarn", "movementMissingTime", "movementMissingReason"})
    void cattleDraftClarifiesPlannerInventedIdsTimesAndObservations(String scenario) throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "SOURCE-" + UUID.randomUUID());
        UUID barn = cattleBarn(owner);
        CattleEffects before = cattleEffects(owner, cattleId);
        String prompt = switch (scenario) {
            case "growthMissingCattle" -> "Ghi nhận cân bò lúc 2026-02-10 09:00 khối lượng 234.567 kg";
            case "growthMissingTime" -> "Ghi nhận cân bò " + cattleId + " khối lượng 234.567 kg";
            case "growthMissingWeight", "growthInventedNote" ->
                    "Ghi nhận cân bò " + cattleId + " lúc 2026-02-10 09:00"
                            + ("growthInventedNote".equals(scenario) ? " khối lượng 234.567 kg" : "");
            case "movementMissingCattle" -> "Chuyển bò đến chuồng " + barn + " lúc 2026-02-10 09:00 lý do phân đàn";
            case "movementMissingBarn" -> "Chuyển bò " + cattleId + " đến chuồng lúc 2026-02-10 09:00 lý do phân đàn";
            case "movementMissingTime" -> "Chuyển bò " + cattleId + " đến chuồng " + barn + " lý do phân đàn";
            case "movementMissingReason" -> "Chuyển bò " + cattleId + " đến chuồng " + barn + " lúc 2026-02-10 09:00";
            default -> throw new IllegalArgumentException(scenario);
        };
        if (scenario.startsWith("growth")) {
            planCattleCommand("growth_record.create", "growthInventedNote".equals(scenario)
                    ? Map.of("cattleId", cattleId, "measuredAt", "2026-02-10T09:00:00",
                            "weightKg", new BigDecimal("234.567"), "note", "cân buổi sáng")
                    : Map.of("cattleId", cattleId, "measuredAt", "2026-02-10T09:00:00",
                            "weightKg", new BigDecimal("234.567")));
        } else {
            planCattleCommand("cattle_movement.create", movementPayload(cattleId, barn));
        }

        JsonNode response = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(response.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(response.path("proposal").isNull()).isTrue();
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(cattleEffects(owner, cattleId)).isEqualTo(before);
    }

    private record CattleEffects(int growth, int movements, int receipts, int audits, int sync,
                                 long lastSequence, String cattleState) { }

    private CattleEffects cattleEffects(Actor actor, UUID cattleId) {
        return new CattleEffects(
                jdbc.queryForObject("SELECT count(*) FROM growth_records WHERE farm_id=?", Integer.class, actor.farmId()),
                jdbc.queryForObject("SELECT count(*) FROM cattle_movement_records WHERE farm_id=?", Integer.class, actor.farmId()),
                jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Integer.class, actor.farmId()),
                jdbc.queryForObject("SELECT count(*) FROM cattle_audit_logs WHERE farm_id=?", Integer.class, actor.farmId()),
                jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Integer.class, actor.farmId()),
                jdbc.queryForObject("SELECT coalesce(max(sequence),0) FROM sync_change_logs WHERE farm_id=?", Long.class, actor.farmId()),
                jdbc.queryForObject("SELECT row_to_json(c)::text FROM cattle c WHERE farm_id=? AND id=?",
                        String.class, actor.farmId(), cattleId));
    }

    private void planCattleCommand(String tool, Map<String, ?> payload) throws Exception {
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                tool, json.readTree(json.writeValueAsString(payload))));
    }

    private JsonNode cattlePreview(Actor actor, UUID conversation, String tool, Map<String, ?> payload,
                                  String prompt) throws Exception {
        planCattleCommand(tool, payload);
        JsonNode preview = json.readTree(draft(actor, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(preview.at("/proposal/toolName").asText()).isEqualTo(tool);
        assertThat(preview.at("/proposal/confirmationStatus").asText()).isEqualTo("PENDING");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(jdbc.queryForObject("SELECT approval_mode FROM agent_action_proposals WHERE id=?",
                String.class, proposalId)).isEqualTo("SELF");
        assertThat(jdbc.queryForObject("SELECT origin FROM agent_action_proposals WHERE id=?",
                String.class, proposalId)).isEqualTo("INTERNAL_AGENT");
        assertThat(count("agent_action_proposals", conversation)).isEqualTo(1);
        return preview;
    }

    private JsonNode cattleBasis(UUID proposalId) throws Exception {
        String stored = jdbc.queryForObject("SELECT execution_basis::text FROM agent_action_proposals WHERE id=?",
                String.class, proposalId);
        assertThat(stored).isNotBlank();
        JsonNode basis = json.readTree(stored);
        assertThat(basis.isObject()).isTrue();
        return basis;
    }

    private UUID cattleBarn(Actor owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                id, owner.farmId(), "B-" + id);
        return id;
    }

    private Map<String, Object> movementPayload(UUID cattleId, UUID barn) {
        return Map.of("cattleId", cattleId, "toBarnId", barn,
                "movedAt", "2026-02-10T09:00:00", "reason", "phân đàn");
    }

    private String movementPrompt(UUID cattleId, UUID barn) {
        return "Chuyển bò " + cattleId + " đến chuồng " + barn + " lúc 2026-02-10 09:00 lý do phân đàn";
    }

    private void moveCattle(Actor owner, UUID cattleId, UUID barn) throws Exception {
        mvc.perform(post("/cattle/{id}/movements", cattleId)
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("toBarnId", barn,
                                "movedAt", "2026-02-09T08:00:00", "reason", "sắp xếp đàn"))))
                .andExpect(status().isCreated());
    }

    private void assertSingleCattleExecution(Actor actor, UUID cattleId, UUID proposalId, CattleEffects before,
                                             String route, String syncType, UUID syncEntity) {
        CattleEffects after = cattleEffects(actor, cattleId);
        assertThat(after.receipts()).isEqualTo(before.receipts() + 1);
        assertThat(after.audits()).isEqualTo(before.audits() + 1);
        assertThat(after.sync()).isEqualTo(before.sync() + 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                + "WHERE farm_id=? AND user_id=? AND method='POST' AND route=? AND command_key=?",
                Integer.class, actor.farmId(), actor.userId(), route, "agent-proposal:" + proposalId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs "
                + "WHERE farm_id=? AND sequence>? AND entity_type=? AND entity_id=? AND operation='UPSERT' AND changed_by=?",
                Integer.class, actor.farmId(), before.lastSequence(), syncType, syncEntity, actor.userId())).isEqualTo(1);
    }

    private void assertCattleDraftClosed(Actor actor, UUID conversation, String prompt) throws Exception {
        var response = mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json").content(json.writeValueAsString(Map.of("content", prompt))))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isIn(201, 400, 403, 404, 409);
        if (response.getStatus() == 201) {
            JsonNode data = json.readTree(response.getContentAsString()).path("data");
            assertThat(data.path("kind").asText()).isIn("CLARIFICATION", "UNSUPPORTED");
            assertThat(data.path("proposal").isNull()).isTrue();
        }
    }

    @Test
    void ownerCanDraftAndExecuteExplicitCareRecordOnce() throws Exception {
        Actor owner = owner();
        Actor actor = owner;
        UUID conversation = conversation(actor);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        String prompt = "Ghi nhận chăm sóc bò " + cattleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "care_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "performedAt", at.toString(),
                        "content", "kiểm tra móng", "result", "bình thường")))));

        JsonNode preview = json.readTree(draft(actor, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
        action(actor, proposalId, "confirm");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
        UUID recordId = UUID.fromString(action(actor, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        assertThat(action(actor, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(recordId.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isEqualTo(1);
    }

    @Test
    void careRecordRequiresObservedResult() throws Exception {
        Actor owner = owner();
        Actor actor = owner;
        UUID conversation = conversation(actor);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "care_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "performedAt", at.toString(),
                        "content", "kiểm tra móng")))));
        String prompt = "Ghi nhận chăm sóc bò " + cattleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng";
        assertThat(json.readTree(draft(actor, conversation, prompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void ownerCanRecordExplicitFeedingOnce() throws Exception {
        Actor owner = owner();
        Actor actor = owner;
        UUID conversation = conversation(actor);
        UUID barnId = UUID.randomUUID();
        UUID feedTypeId = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barnId, owner.farmId(), "B-" + barnId);
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status) "
                        + "VALUES (?,?,?,'kg',1000,'ACTIVE')",
                feedTypeId, owner.farmId(), "F-" + feedTypeId);
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        String prompt = "Ghi nhận cho ăn tại chuồng " + barnId + " loại thức ăn " + feedTypeId
                + " lúc " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " số lượng 5 kg";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_log.create", json.readTree(json.writeValueAsString(Map.of(
                        "barnId", barnId.toString(), "feedTypeId", feedTypeId.toString(),
                        "actualQuantity", 5, "fedAt", at.toString())))));
        JsonNode preview = json.readTree(draft(actor, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(actor, proposalId, "confirm");
        UUID recordId = UUID.fromString(action(actor, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        assertThat(action(actor, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(recordId.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_feed_logs WHERE farm_id=?",
                Integer.class, owner.farmId())).isEqualTo(1);
    }

    @Test
    void ownerCanRecordExplicitVaccinationOnce() throws Exception {
        Actor owner = owner();
        Actor actor = owner;
        UUID conversation = conversation(actor);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        String prompt = "Ghi nhận tiêm phòng bò " + cattleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " vaccine LSD-Vax liều 2 ml";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "vaccineName", "LSD-Vax",
                        "dosage", "2 ml", "vaccinatedAt", at.toString())))));
        JsonNode preview = json.readTree(draft(actor, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(actor, proposalId, "confirm");
        UUID recordId = UUID.fromString(action(actor, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        assertThat(action(actor, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(recordId.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isEqualTo(1);
    }

    @Test
    void actualRecordWithoutQuantityOrDoseOnlyClarifies() throws Exception {
        Actor owner = owner();
        Actor actor = owner;
        UUID conversation = conversation(actor);
        UUID barnId = UUID.randomUUID();
        UUID feedTypeId = UUID.randomUUID();
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_log.create", json.readTree(json.writeValueAsString(Map.of(
                        "barnId", barnId.toString(), "feedTypeId", feedTypeId.toString(),
                        "fedAt", at.toString())))));
        String feedPrompt = "Ghi nhận cho ăn tại chuồng " + barnId + " loại thức ăn " + feedTypeId
                + " lúc " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        assertThat(json.readTree(draft(actor, conversation, feedPrompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");

        UUID cattleId = UUID.randomUUID();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "vaccineName", "LSD-Vax",
                        "vaccinatedAt", at.toString())))));
        String vaccinationPrompt = "Ghi nhận tiêm phòng bò " + cattleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " vaccine LSD-Vax";
        assertThat(json.readTree(draft(actor, conversation, vaccinationPrompt, 201))
                .at("/data/kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void anotherMemberCannotExecuteTheOwnersCareRecordProposal() throws Exception {
        Actor owner = owner();
        Actor actor = owner;
        Actor other = worker(owner);
        UUID conversation = conversation(actor);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        UUID memberId = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",
                UUID.class, owner.farmId(), actor.userId());
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        String scheduleBody = mvc.perform(post("/care-schedules")
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId())
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("cattleId", cattleId,
                                "taskContent", "kiểm tra móng", "scheduledAt", future().toString(),
                                "priority", "NORMAL", "assignedMembershipId", memberId, "durationMinutes", 30))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID scheduleId = UUID.fromString(json.readTree(scheduleBody).at("/data/id").asText());
        jdbc.update("UPDATE care_schedules SET scheduled_at=? WHERE id=?", at.minusMinutes(10), scheduleId);
        String prompt = "Ghi nhận chăm sóc bò " + cattleId + " theo lịch " + scheduleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "care_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "scheduleId", scheduleId.toString(),
                        "performedAt", at.toString(), "content", "kiểm tra móng",
                        "result", "bình thường")))));
        UUID proposalId = UUID.fromString(json.readTree(draft(actor, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(actor, proposalId, "confirm");
        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .header("Authorization", "Bearer " + other.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
    }

    @Test
    void assignedCareRecordCompletesItsScheduleOnce() throws Exception {
        Actor owner = owner();
        Actor actor = owner;
        UUID conversation = conversation(actor);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        UUID memberId = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",
                UUID.class, owner.farmId(), actor.userId());
        UUID scheduleId = UUID.randomUUID();
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        jdbc.update("INSERT INTO care_schedules(id,farm_id,cattle_id,task_content,scheduled_at,priority,"
                        + "assigned_membership_id,status,created_by) "
                        + "VALUES (?,?,?,'kiểm tra móng',?,'NORMAL',?,'PLANNED',?)",
                scheduleId, owner.farmId(), cattleId, at.minusMinutes(10), memberId, owner.userId());
        String prompt = "Ghi nhận chăm sóc bò " + cattleId + " theo lịch " + scheduleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "care_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "scheduleId", scheduleId.toString(),
                        "performedAt", at.toString(), "content", "kiểm tra móng",
                        "result", "bình thường")))));
        UUID proposalId = UUID.fromString(json.readTree(draft(actor, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(actor, proposalId, "confirm");
        action(actor, proposalId, "execute");
        action(actor, proposalId, "execute");
        assertThat(jdbc.queryForObject("SELECT status FROM care_schedules WHERE id=?", String.class,
                scheduleId)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE schedule_id=?",
                Integer.class, scheduleId)).isEqualTo(1);
    }

    @Test
    void completedVaccinationTargetRejectsExecutionWithoutNewRecord() throws Exception {
        Actor owner = owner();
        Actor actor = owner;
        UUID conversation = conversation(actor);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        UUID memberId = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",
                UUID.class, owner.farmId(), actor.userId());
        UUID scheduleId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        jdbc.update("INSERT INTO vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,"
                        + "planned_dosage,scheduled_date,assigned_membership_id,status,created_by) "
                        + "VALUES (?,?,'CATTLE','LSD-Vax','LSD','2 ml',?,?,'PLANNED',?)",
                scheduleId, owner.farmId(), at.toLocalDate(), memberId, owner.userId());
        jdbc.update("INSERT INTO vaccination_targets(id,farm_id,schedule_id,cattle_id,selected,status) "
                        + "VALUES (?,?,?,?,true,'PENDING')",
                targetId, owner.farmId(), scheduleId, cattleId);
        String prompt = "Ghi nhận tiêm phòng bò " + cattleId + " lịch " + scheduleId
                + " mục tiêu " + targetId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " vaccine LSD-Vax liều 2 ml";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "scheduleId", scheduleId.toString(),
                        "targetId", targetId.toString(), "vaccineName", "LSD-Vax",
                        "dosage", "2 ml", "vaccinatedAt", at.toString())))));
        UUID proposalId = UUID.fromString(json.readTree(draft(actor, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(actor, proposalId, "confirm");
        jdbc.update("UPDATE vaccination_targets SET status='COMPLETED' WHERE id=?", targetId);
        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
    }

    @Test
    void workersCannotDraftActualRecordsThroughTheAgent() throws Exception {
        // Field workers report through owner-reviewed workflows; the agent never writes records for them.
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        UUID cattleId = cattle(owner, "NOWRITE-" + UUID.randomUUID());
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).minusHours(1).withSecond(0).withNano(0);
        String when = at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        for (String prompt : List.of(
                "Ghi nhận chăm sóc bò " + cattleId + " lúc " + when + " nội dung kiểm tra móng, kết quả bình thường",
                "Ghi nhận tiêm phòng bò " + cattleId + " lúc " + when + " vaccine LSD-Vax liều 2 ml",
                "Ghi nhận cân bò " + cattleId + " lúc " + when + " khối lượng 320 kg",
                "Ghi nhận cho ăn lúc " + when + " số lượng 5 kg")) {
            draft(worker, conversation, prompt, 403);
        }
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
        assertThat(cattleEffects(owner, cattleId).growth()).isZero();
    }

    private Actor worker(Actor owner) throws Exception {
        Actor account = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farmId(), account.userId());
        entityManager.clear();
        return new Actor(account.token(), owner.farmId(), account.userId());
    }

    @Test
    void salePlanDraftConfirmsWithoutMutationAndExecutesOnce() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "SALE-" + UUID.randomUUID());
        LocalDate date = LocalDate.now().plusDays(15);
        String name = "Đợt A";
        String prompt = "Lập kế hoạch xuất bán " + name + " ngày " + date + " cho bò " + cattleId;
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", name, "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", cattleId.toString(),
                                "preparationStatus", "PLANNED")))))));

        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(preview.path("message").asText()).contains("chưa thể ước tính doanh thu");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class,
                owner.farmId())).isZero();

        action(owner, proposalId, "confirm");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class,
                owner.farmId())).isZero();
        JsonNode executed = action(owner, proposalId, "execute");
        UUID planId = UUID.fromString(executed.at("/data/executionResult/resourceId").asText());
        assertThat(executed.at("/data/executionResult/resourceType").asText()).isEqualTo("SALE_PLAN");
        assertThat(action(owner, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(planId.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class,
                owner.farmId())).isEqualTo(1);
        String planBody = mvc.perform(get("/sale-plans/{id}", planId)
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(planBody).at("/data/estimate/totalExpectedRevenue").isNull()).isTrue();
    }

    @Test
    void salePlanRejectsInventedPriceAndDuplicateCattleBeforeProposal() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "SALE-" + UUID.randomUUID());
        LocalDate date = LocalDate.now().plusDays(15);
        String prompt = "Lập kế hoạch xuất bán Đợt A ngày " + date + " cho bò " + cattleId;
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt A", "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", cattleId.toString(),
                                "expectedPricePerKg", 90000, "preparationStatus", "PLANNED")))))));
        assertThat(json.readTree(draft(owner, conversation, prompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();

        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt A", "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", cattleId.toString(), "preparationStatus", "PLANNED"),
                                Map.of("cattleId", cattleId.toString(), "preparationStatus", "PLANNED")))))));
        assertThat(json.readTree(draft(owner, conversation, prompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();

        Actor other = owner();
        UUID foreignCattle = cattle(other, "SALE-" + UUID.randomUUID());
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt A", "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", foreignCattle.toString(),
                                "preparationStatus", "PLANNED")))))));
        assertThat(json.readTree(draft(owner, conversation,
                "Lập kế hoạch xuất bán Đợt A ngày " + date + " cho bò " + foreignCattle, 201))
                .at("/data/kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void salePlanUsesOnlyExplicitWeightAndPriceForRevenue() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "SALE-" + UUID.randomUUID());
        LocalDate date = LocalDate.now().plusDays(15);
        String prompt = "Lập kế hoạch xuất bán Đợt C ngày " + date + " cho bò " + cattleId
                + " khối lượng 200 kg, đơn giá 90000 VND/kg";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt C", "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", cattleId.toString(),
                                "expectedWeightKg", 200, "expectedPricePerKg", 90000,
                                "preparationStatus", "PLANNED")))))));
        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(preview.path("message").asText()).doesNotContain("chưa thể ước tính doanh thu");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        UUID planId = UUID.fromString(action(owner, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        String body = mvc.perform(get("/sale-plans/{id}", planId)
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(body).at("/data/estimate/totalExpectedRevenue").decimalValue())
                .isEqualByComparingTo("18000000.00");
    }

    @Test
    void salePlanRejectsTwentyOneCattleAndOversizePayloadBeforeInsert() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        LocalDate date = LocalDate.now().plusDays(15);
        List<UUID> tooMany = IntStream.range(0, 21).mapToObj(index -> UUID.randomUUID()).toList();
        List<Map<String, String>> tooManyItems = tooMany.stream()
                .map(id -> Map.of("cattleId", id.toString(), "preparationStatus", "PLANNED"))
                .toList();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt B", "expectedSaleDate", date.toString(), "items", tooManyItems)))));
        String prompt = "Lập kế hoạch xuất bán Đợt B ngày " + date + " cho bò "
                + String.join(" ", tooMany.stream().map(id -> id.toString()).toList());
        assertThat(json.readTree(draft(owner, conversation, prompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();

        List<UUID> cattleIds = IntStream.range(0, 6)
                .mapToObj(index -> {
                    try {
                        return cattle(owner, "SALE-" + UUID.randomUUID());
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                }).toList();
        String note = "x".repeat(1400);
        List<Map<String, String>> items = cattleIds.stream().map(id -> Map.of(
                "cattleId", id.toString(), "preparationStatus", "PLANNED", "note", note)).toList();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt B", "expectedSaleDate", date.toString(), "items", items)))));
        String largePrompt = "Lập kế hoạch xuất bán Đợt B ngày " + date + " cho bò "
                + String.join(" ", cattleIds.stream().map(id -> id.toString()).toList()) + " ghi chú " + note;
        draft(owner, conversation, largePrompt, 400);
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void ownerDraftStoresProposalAndTwoMessagesButNeverCreatesCare() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        String code = "DRAFT-" + UUID.randomUUID();
        UUID cattle = cattle(owner, code);
        LocalDateTime at = future();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.Propose(
                code, "Vệ sinh chuồng", at.toString(), "NORMAL", 30));

        String response = draft(owner, conversation, prompt(code, at), 201);
        JsonNode data = json.readTree(response).path("data");
        assertThat(data.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(data.at("/proposal/proposedChanges/cattleId").asText()).isEqualTo(cattle.toString());
        assertThat(data.at("/proposal/confirmationStatus").asText()).isEqualTo("PENDING");
        assertThat(count("agent_action_proposals", conversation)).isEqualTo(1);
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class,
                owner.farmId())).isZero();
    }

    @Test
    void missingDetailsAndClinicalPromptProduceSafeExchangeWithoutProposal() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS,
                AgentActionDraftChoice.MissingField.SCHEDULED_AT));
        JsonNode missing = json.readTree(draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 201)).path("data");
        assertThat(missing.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(missing.path("proposal").isNull()).isTrue();
        assertThat(missing.path("message").asText()).containsIgnoringCase("ngày");

        String code = "DRAFT-" + UUID.randomUUID();
        cattle(owner, code);
        LocalDateTime at = future();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.Propose(
                code, "Chăm sóc", at.toString(), "NORMAL", 30));
        JsonNode clinical = json.readTree(draft(owner, conversation,
                "Kê đơn thuốc cho " + code + " ngày " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")), 201))
                .path("data");
        assertThat(clinical.path("kind").asText()).isEqualTo("UNSUPPORTED");
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(4);
    }

    @Test
    void typedWorkDraftWithUnknownAssigneeAsksForClarification() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID assignee = UUID.randomUUID();
        LocalDateTime start = future();
        LocalDateTime due = start.plusHours(1);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "work_task.create", json.readTree(json.writeValueAsString(Map.of(
                        "title", "Kiểm tra chuồng", "assignedMembershipId", assignee.toString(),
                        "scheduledAt", start.toString(), "dueAt", due.toString(), "busyUntil", due.toString(), "priority", "NORMAL")))));
        String prompt = "Tạo việc Kiểm tra chuồng cho " + assignee + " từ "
                + start.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " đến "
                + due.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));

        JsonNode response = json.readTree(draft(owner, conversation, prompt, 201)).path("data");

        assertThat(response.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(response.path("proposal").isNull()).isTrue();
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
    }

    @Test
    void typedWorkDraftWithModelInventedDueTimeAsksForClarification() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID assignee = UUID.randomUUID();
        LocalDateTime start = future();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "work_task.create", json.readTree(json.writeValueAsString(Map.of(
                        "title", "Kiểm tra chuồng", "assignedMembershipId", assignee.toString(),
                        "scheduledAt", start.toString(), "dueAt", start.plusHours(1).toString(), "busyUntil", start.plusHours(1).toString(),
                        "priority", "NORMAL")))));
        String prompt = "Tạo việc Kiểm tra chuồng cho " + assignee + " lúc "
                + start.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));

        JsonNode response = json.readTree(draft(owner, conversation, prompt, 201)).path("data");

        assertThat(response.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(response.path("proposal").isNull()).isTrue();
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
    }

    @Test
    void ownerWorkDraftPreviewConfirmExecuteOnce() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID assignee = jdbc.queryForObject(
                "SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class,
                owner.farmId(), owner.userId());
        LocalDateTime start = future();
        LocalDateTime due = start.plusHours(1);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "work_task.create", json.readTree(json.writeValueAsString(Map.of(
                        "title", "Kiểm tra chuồng", "assignedMembershipId", assignee.toString(),
                        "scheduledAt", start.toString(), "dueAt", due.toString(), "busyUntil", due.toString(), "priority", "NORMAL")))));
        String prompt = "Tạo việc Kiểm tra chuồng cho " + assignee + " từ "
                + start.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " đến "
                + due.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));

        JsonNode draft = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(draft.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(draft.at("/proposal/toolName").asText()).isEqualTo("work_task.create");
        assertThat(draft.at("/proposal/proposedChanges/assignedMembershipId").asText())
                .isEqualTo(assignee.toString());
        UUID proposalId = UUID.fromString(draft.at("/proposal/proposalId").asText());
        assertThat(workCount(owner.farmId())).isZero();

        JsonNode confirmed = action(owner, proposalId, "confirm");
        assertThat(confirmed.at("/data/confirmationStatus").asText())
                .isEqualTo("CONFIRMED_PENDING_EXECUTION");
        assertThat(workCount(owner.farmId())).isZero();

        JsonNode executed = action(owner, proposalId, "execute");
        UUID taskId = UUID.fromString(executed.at("/data/executionResult/resourceId").asText());
        assertThat(executed.at("/data/executionResult/resourceType").asText()).isEqualTo("WORK_TASK");
        assertThat(workCount(owner.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT assigned_membership_id FROM work_tasks WHERE id=?",
                UUID.class, taskId)).isEqualTo(assignee);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? "
                + "AND related_resource_type='WORK_TASK' AND related_resource_id=?",
                Integer.class, owner.farmId(), taskId)).isEqualTo(1);
        assertThat(action(owner, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(taskId.toString());
        assertThat(workCount(owner.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isEqualTo(1);
    }

    @Test
    void ownerFeedingDraftPreviewConfirmExecuteOnce() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barn, owner.farmId(), "North barn");
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) "
                        + "VALUES (?,?,'Hay','kg',1,0,'ACTIVE')", feed, owner.farmId());
        LocalDateTime at = future();
        String date = at.toLocalDate().toString();
        String time = at.toLocalTime().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "barnId", barn.toString(), "feedTypeId", feed.toString(),
                        "plannedQuantity", 5.5, "scheduledTime", time, "startDate", date,
                        "endDate", date, "frequency", "ONCE", "durationMinutes", 30)))));
        String prompt = "Lập lịch cho ăn chuồng " + barn + " loại thức ăn " + feed
                + " lượng 5.5 kg vào " + date + " " + time + " một lần trong 30 phút";

        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(preview.at("/proposal/toolName").asText()).isEqualTo("feeding_schedule.create");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(feedingCount(owner.farmId())).isZero();
        action(owner, proposalId, "confirm");
        assertThat(feedingCount(owner.farmId())).isZero();

        JsonNode result = action(owner, proposalId, "execute");
        UUID scheduleId = UUID.fromString(result.at("/data/executionResult/resourceId").asText());
        assertThat(result.at("/data/executionResult/resourceType").asText()).isEqualTo("FEEDING_SCHEDULE");
        assertThat(feedingCount(owner.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT feed_type_id FROM feeding_schedules WHERE id=?",
                UUID.class, scheduleId)).isEqualTo(feed);
        assertThat(action(owner, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(scheduleId.toString());
        assertThat(feedingCount(owner.farmId())).isEqualTo(1);
    }

    @Test
    void feedingBatchTargetUsesForwardCompatibleTargetKind() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID batch = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,status) "
                        + "VALUES (?,?,'Batch','2026-01-01','ACTIVE')", batch, owner.farmId());
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) "
                        + "VALUES (?,?,'Hay','kg',1,0,'ACTIVE')", feed, owner.farmId());
        LocalDateTime at = future();
        String date = at.toLocalDate().toString();
        String time = at.toLocalTime().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "productionBatchId", batch.toString(), "feedTypeId", feed.toString(),
                        "plannedQuantity", 5.5, "scheduledTime", time, "startDate", date,
                        "endDate", date, "frequency", "ONCE", "durationMinutes", 30)))));
        String prompt = "Lập lịch cho ăn lô " + batch + " loại thức ăn " + feed
                + " lượng 5.5 kg vào " + date + " " + time + " một lần trong 30 phút";

        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.at("/proposal/targetResource/kind").asText()).isEqualTo("PRODUCTION_BATCH");
        assertThat(preview.at("/proposal/targetResource/id").asText()).isEqualTo(batch.toString());
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        UUID scheduleId = UUID.fromString(action(owner, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        assertThat(jdbc.queryForObject("SELECT production_batch_id FROM feeding_schedules WHERE id=?",
                UUID.class, scheduleId)).isEqualTo(batch);
    }

    @Test
    void inactiveFeedTypeAfterConfirmCannotExecute() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barn, owner.farmId(), "North barn");
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) "
                        + "VALUES (?,?,'Hay','kg',1,0,'ACTIVE')", feed, owner.farmId());
        LocalDateTime at = future();
        String date = at.toLocalDate().toString();
        String time = at.toLocalTime().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "barnId", barn.toString(), "feedTypeId", feed.toString(),
                        "plannedQuantity", 5.5, "scheduledTime", time, "startDate", date,
                        "endDate", date, "frequency", "ONCE", "durationMinutes", 30)))));
        String prompt = "Lập lịch cho ăn chuồng " + barn + " loại thức ăn " + feed
                + " lượng 5.5 kg vào " + date + " " + time + " một lần trong 30 phút";
        UUID proposalId = UUID.fromString(json.readTree(draft(owner, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        jdbc.update("UPDATE feed_types SET status='INACTIVE' WHERE id=?", feed);

        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isConflict());
        assertThat(feedingCount(owner.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isZero();
    }

    @Test
    void ownerVaccinationDraftPreviewConfirmExecuteOnceForExplicitCattle() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID first = cattle(owner, "VAX-" + UUID.randomUUID());
        UUID second = cattle(owner, "VAX-" + UUID.randomUUID());
        String date = future().toLocalDate().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "targetScope", "CATTLE", "cattleIds", new UUID[]{first, second},
                        "vaccineName", "VaxA", "preventedDisease", "LSD",
                        "plannedDosage", "2 ml", "scheduledDate", date, "scheduledTime", "08:30", "durationMinutes", 30)))));
        String prompt = "Lập lịch tiêm phòng LSD bằng VaxA liều 2 ml cho bò " + first
                + " và " + second + " ngày " + date + " 08:30 trong 30 phút";

        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(preview.at("/proposal/toolName").asText()).isEqualTo("vaccination_schedule.create");
        assertThat(preview.at("/proposal/proposedChanges/cattleIds").size()).isEqualTo(2);
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(vaccinationCount(owner.farmId())).isZero();
        action(owner, proposalId, "confirm");
        assertThat(vaccinationCount(owner.farmId())).isZero();

        JsonNode result = action(owner, proposalId, "execute");
        UUID scheduleId = UUID.fromString(result.at("/data/executionResult/resourceId").asText());
        assertThat(result.at("/data/executionResult/resourceType").asText())
                .isEqualTo("VACCINATION_SCHEDULE");
        assertThat(vaccinationCount(owner.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_targets "
                + "WHERE farm_id=? AND schedule_id=? AND selected=true",
                Integer.class, owner.farmId(), scheduleId)).isEqualTo(2);
        assertThat(action(owner, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(scheduleId.toString());
        assertThat(vaccinationCount(owner.farmId())).isEqualTo(1);
    }

    @Test
    void soldCattleAfterVaccinationConfirmCannotExecute() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "VAX-" + UUID.randomUUID());
        String date = future().toLocalDate().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "targetScope", "CATTLE", "cattleIds", new UUID[]{cattleId},
                        "vaccineName", "VaxA", "preventedDisease", "LSD",
                        "plannedDosage", "2 ml", "scheduledDate", date, "scheduledTime", "08:30", "durationMinutes", 30)))));
        String prompt = "Lập lịch tiêm phòng LSD bằng VaxA liều 2 ml cho bò " + cattleId
                + " ngày " + date + " 08:30 trong 30 phút";
        UUID proposalId = UUID.fromString(json.readTree(draft(owner, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        jdbc.update("UPDATE cattle SET status='SOLD' WHERE id=? AND farm_id=?", cattleId, owner.farmId());

        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isConflict());
        assertThat(vaccinationCount(owner.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isZero();
    }

    @Test
    void vaccinationWithTwentyOneCattleCreatesNoProposal() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        List<UUID> cattleIds = IntStream.range(0, 21).mapToObj(i -> UUID.randomUUID()).toList();
        String date = future().toLocalDate().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "targetScope", "CATTLE", "cattleIds", cattleIds,
                        "vaccineName", "VaxA", "preventedDisease", "LSD",
                        "plannedDosage", "2 ml", "scheduledDate", date, "scheduledTime", "08:30", "durationMinutes", 30)))));
        String prompt = "Lập lịch tiêm phòng LSD bằng VaxA liều 2 ml cho bò "
                + String.join(" và ", cattleIds.stream().map(UUID::toString).toList())
                + " ngày " + date + " 08:30 trong 30 phút";

        JsonNode response = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(response.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(vaccinationCount(owner.farmId())).isZero();
    }

    @Test
    void workAssigneeDisabledAfterConfirmCannotExecute() throws Exception {
        Actor owner = owner();
        Actor other = owner();
        UUID conversation = conversation(owner);
        UUID assignee = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                assignee, owner.farmId(), other.userId());
        LocalDateTime start = future();
        LocalDateTime due = start.plusHours(1);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "work_task.create", json.readTree(json.writeValueAsString(Map.of(
                        "title", "Kiểm tra chuồng", "assignedMembershipId", assignee.toString(),
                        "scheduledAt", start.toString(), "dueAt", due.toString(), "busyUntil", due.toString(), "priority", "NORMAL")))));
        String prompt = "Tạo việc Kiểm tra chuồng cho " + assignee + " từ "
                + start.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " đến "
                + due.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", assignee);
        entityManager.clear();

        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isConflict());
        assertThat(workCount(owner.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isZero();
    }

    @Test
    void revokedOwnerAfterPlannerCallLeavesNoProposalOrMessages() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenAnswer(invocation -> {
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                    owner.farmId(), owner.userId());
            entityManager.clear();
            return new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null);
        });
        draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 403);
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isZero();
    }

    @Test
    void unavailablePlannerStoresOnlyGenericFailureExchange() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE, "SECRET MODEL PAYLOAD"));
        String response = draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 503);
        assertThat(response).doesNotContain("SECRET MODEL PAYLOAD");
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT content FROM agent_messages WHERE conversation_id=? AND role='ASSISTANT'",
                String.class, conversation)).doesNotContain("SECRET");
    }

    @Test
    void draftCannotAddTwoMessagesWhenConversationAlreadyHas99() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        for (int i = 0; i < 99; i++) {
            jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                            + "VALUES (?,?,?,'USER','existing')", UUID.randomUUID(), conversation, owner.farmId());
        }
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 409);
        assertThat(count("agent_messages", conversation)).isEqualTo(99);
        assertThat(count("agent_action_proposals", conversation)).isZero();
        jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                        + "VALUES (?,?,?,'USER','existing')", UUID.randomUUID(), conversation, owner.farmId());
        draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 409);
        assertThat(count("agent_messages", conversation)).isEqualTo(100);
    }

    @Test
    void foreignConversationRemainsHiddenAfterWorkerJoinsFarm() throws Exception {
        Actor owner = owner();
        Actor other = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        draft(other, owner.farmId(), conversation, "Vệ sinh BO-01 ngày mai", 403);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farmId(), other.userId());
        entityManager.clear();
        // A worker is refused by the owner-only drafting rule before the foreign conversation is even looked up.
        draft(other, owner.farmId(), conversation, "Vệ sinh BO-01 ngày mai", 403);
        draft(other, other.farmId(), conversation, "Vệ sinh BO-01 ngày mai", 404);
        assertThat(count("agent_messages", conversation)).isZero();
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void draftRejectsMalformedAndUnexpectedRequestFields() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        String[] invalidBodies = {
                "{}", "{\"content\":\"\"}", "{\"content\":null}",
                "{\"content\":25}", "{\"content\":\"x\",\"farmId\":\"forged\"}",
                json.writeValueAsString(Map.of("content", "x".repeat(2001))),
                json.writeValueAsString(Map.of("content", "Vệ sinh\0chuồng"))
        };
        for (String body : invalidBodies) {
            mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                            .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                            .header("Authorization", "Bearer " + owner.token())
                            .header("X-Farm-Id", owner.farmId())
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType("application/json").content("{\"content\":\"Vệ sinh BO-01\"}"))
                .andExpect(status().isBadRequest());
        assertThat(count("agent_messages", conversation)).isZero();
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    private String draft(Actor actor, UUID conversation, String content, int expectedStatus) throws Exception {
        return draft(actor, actor.farmId(), conversation, content, expectedStatus);
    }

    private String draft(Actor actor, UUID selectedFarm, UUID conversation,
                         String content, int expectedStatus) throws Exception {
        return mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .header("Accept-Language", "vi")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", selectedFarm)
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
    }

    private int count(String table, UUID conversation) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE conversation_id=?",
                Integer.class, conversation);
    }

    private int workCount(UUID farmId) {
        return jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?",
                Integer.class, farmId);
    }

    private int feedingCount(UUID farmId) {
        return jdbc.queryForObject("SELECT count(*) FROM feeding_schedules WHERE farm_id=?",
                Integer.class, farmId);
    }

    private int vaccinationCount(UUID farmId) {
        return jdbc.queryForObject("SELECT count(*) FROM vaccination_schedules WHERE farm_id=?",
                Integer.class, farmId);
    }

    private JsonNode action(Actor actor, UUID proposalId, String operation) throws Exception {
        String body = mvc.perform(post("/agent/action-proposals/{id}/{operation}", proposalId, operation)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private String prompt(String code, LocalDateTime at) {
        return "Vệ sinh chuồng cho " + code + " ngày " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " trong 30 phút";
    }

    private LocalDateTime future() {
        return LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(2).withSecond(0).withNano(0);
    }

    private Actor owner() throws Exception {
        String name = "draft_" + UUID.randomUUID().toString().replace("-", "");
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
                        .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }

    private UUID cattle(Actor actor, String code) throws Exception {
        String response = mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", code, "breed", "Brahman",
                                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                                "entryDate", "2026-01-01", "purchasePrice", 1000,
                                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }
}
