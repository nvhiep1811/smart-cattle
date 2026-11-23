package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.dialogue.AgentActionProposalService;
import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.MessageRequest;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationService;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceGenerator;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisService;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real tenant/policy/domain transactions; only external AI and storage ports are replaced. */
@SpringBootTest(properties = {"spring.flyway.default-schema=entitlement_ai_verify",
        "spring.jpa.properties.hibernate.default_schema=entitlement_ai_verify",
        "spring.datasource.hikari.schema=entitlement_ai_verify",
        "app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true"})
@AutoConfigureMockMvc
@Import(EntitlementEnforceTestConfiguration.class)
class AiEntitlementIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired AgentConversationService conversations;
    @Autowired UserRepository users;
    @Autowired AgentActionProposalService proposals;
    @Autowired BusinessActionRegistry tools;
    @Autowired DiagnosisService diagnosis;
    @MockitoBean AgentIntentPlanner planner;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) AgentAdviceGenerator generator;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) AgentActionDraftPlanner drafts;
    @MockitoBean VisionClient vision;
    @MockitoBean DiagnosisImageStorage storage;
    private final List<Actor> actors = new ArrayList<>();

    record Actor(String token, UUID farm, UUID user) { }

    @BeforeEach void configureSyntheticPolicyAndExternalPorts() {
        when(planner.plan(any(AiInvocationContext.class), anyString(), anyList())).thenAnswer(call -> {
            call.getArgument(0, AiInvocationContext.class).requireLegacyAllowed();
            return planner.plan(call.getArgument(1, String.class), call.getArgument(2));
        });
        when(generator.generate(any())).thenThrow(new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.NO_DISPATCH));
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo("entitlement_ai_verify");
        EntitlementTestFixtures.configure(jdbc,
                jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default=true", UUID.class));
        when(planner.plan(anyString(), anyList())).thenReturn(advice());
        when(drafts.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS, AgentActionDraftChoice.MissingField.MULTIPLE));
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(result());
        when(storage.putTemporary(anyString(), any(byte[].class), eq("image/png")))
                .thenAnswer(call -> new DiagnosisImageStorage.StoredImage(call.getArgument(0), "image/png",
                        ((byte[]) call.getArgument(1)).length));
    }

    @AfterEach void cleanOnlyOwnedFixtures() {
        SecurityContextHolder.clearContext();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : actors) {
                jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?",a.farm());
                for(String table:List.of("work_time_slots","work_time_plan_history","work_time_plans","work_execution_rounds","work_tasks"))jdbc.update("delete from "+table+" where farm_id=?",a.farm());
                jdbc.update("DELETE FROM diagnosis_image_cleanup_tasks WHERE object_key LIKE ?", "farms/" + a.farm() + "/%");
                jdbc.update("DELETE FROM agent_action_proposal_events WHERE proposal_id IN (SELECT id FROM agent_action_proposals WHERE farm_id=?)", a.farm());
                for (String table : List.of("farm_ai_operations", "farm_ai_usage_buckets",
                        "agent_action_proposals", "agent_conversations", "diagnosis_records",
                        "diagnosis_previews", "care_records", "care_schedules", "operations_audit_logs", "expense_records",
                        "cattle_batch_memberships", "cattle_command_receipts", "cattle_audit_logs", "growth_records",
                        "cattle_intake_records", "cattle", "farm_entitlement_terms", "farm_subscriptions",
                        "farm_memberships", "sync_change_logs", "sync_farm_counters")) {
                    jdbc.update("DELETE FROM " + table + " WHERE farm_id=?", a.farm());
                }
                jdbc.update("DELETE FROM farms WHERE id=?", a.farm());
            }
            actors.forEach(a -> jdbc.update("DELETE FROM users WHERE id=?", a.user()));
        });
    }

    @Test void missingAgentCapabilityDeniesConversationCreation() throws Exception {
        Actor a = owner(); policy(a, List.of("AI_VISION"));
        request(as(post("/agent/conversations"), a), null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        assertThat(count("agent_conversations", a)).isZero();
        verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void missingAgentCapabilityDeniesMessageBeforeInferenceOrHistoryWrite() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a); policy(a, List.of("AI_VISION"));
        request(as(post("/agent/conversations/{id}/messages", conversation), a), Map.of("content", "Tư vấn chăm sóc"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        assertThat(count("agent_messages", a)).isZero();
        verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void missingAgentCapabilityDeniesDraftBeforeInferenceOrProposalWrite() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a); policy(a, List.of());
        request(as(post("/agent/conversations/{id}/action-drafts", conversation), a), Map.of("content", "Tạo lịch chăm sóc"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        assertThat(count("agent_action_proposals", a)).isZero();
        assertThat(count("agent_messages", a)).isZero();
        verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void deniedVisionDoesNotUploadOrInfer() throws Exception {
        Actor a = owner(); UUID cattle = cattle(a); policy(a, List.of("AI_AGENT"));
        preview(a, cattle, png()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        assertThat(count("diagnosis_previews", a)).isZero();
        assertThat(count("diagnosis_records", a)).isZero();
        verifyNoInteractions(vision, storage);
    }

    @Test void newProposalCannotBypassCapabilityWithValidManualPayload() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a), cattle = cattle(a); policy(a, List.of());
        request(as(post("/agent/conversations/{id}/action-proposals", conversation), a), care(cattle))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        assertThat(count("agent_action_proposals", a)).isZero();
    }

    @Test void downgradeBlocksFirstConfirmationWithoutConsumingTheProposal() throws Exception {
        Actor a = owner(); UUID proposal = proposal(a); policy(a, List.of());
        request(action(a, proposal, "confirm"), null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?",
                String.class, proposal)).isEqualTo("PENDING");
        assertThat(eventCount(proposal, "CONFIRM")).isZero();
    }

    @Test void downgradeBetweenConfirmationAndExecutionBlocksNewMutationButNotDirectCare() throws Exception {
        Actor a = owner(); UUID cattle = cattle(a), conversation = conversation(a);
        UUID proposal = id(call(as(post("/agent/conversations/{id}/action-proposals", conversation), a), care(cattle), 201), "proposalId");
        call(action(a, proposal, "confirm"), null, 200); policy(a, List.of());
        request(action(a, proposal, "execute"), null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        assertThat(count("care_schedules", a)).isZero();
        assertThat(eventCount(proposal, "EXEC_OK")).isZero();
        assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?",
                String.class, proposal)).isEqualTo("NOT_EXECUTED");
        call(as(post("/care-schedules"), a).header("Idempotency-Key", UUID.randomUUID()), care(cattle), 201);
        assertThat(count("care_schedules", a)).isEqualTo(1);
        policy(a, List.of("AI_AGENT"));
        call(action(a, proposal, "execute"), null, 200);
        assertThat(count("care_schedules", a)).isEqualTo(2);
    }

    @Test void succeededExecutionReplaySurvivesDowngrade() throws Exception {
        Actor a = owner(); UUID proposal = proposal(a);
        call(action(a, proposal, "confirm"), null, 200);
        JsonNode first = call(action(a, proposal, "execute"), null, 200);
        long audits = count("operations_audit_logs", a), receipts = count("cattle_command_receipts", a);
        policy(a, List.of());
        JsonNode replay = call(action(a, proposal, "execute"), null, 200);
        assertThat(replay.at("/executionResult/resourceId").asString()).isEqualTo(first.at("/executionResult/resourceId").asString());
        assertThat(replay.path("auditReference").asString()).isEqualTo(first.path("auditReference").asString());
        assertThat(count("care_schedules", a)).isEqualTo(1);
        assertThat(count("operations_audit_logs", a)).isEqualTo(audits);
        assertThat(count("cattle_command_receipts", a)).isEqualTo(receipts);
        assertThat(eventCount(proposal, "EXEC_OK")).isEqualTo(1);
    }

    @Test void historyAndRejectionRemainAvailableAfterDowngrade() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a), proposal = proposal(a);
        call(as(post("/agent/conversations/{id}/messages", conversation), a), Map.of("content", "Chăm sóc tổng quát"), 201);
        policy(a, List.of());
        call(as(get("/agent/conversations/{id}", conversation), a), null, 200);
        call(as(get("/agent/action-proposals/{id}", proposal), a), null, 200);
        assertThat(call(action(a, proposal, "reject"), null, 200).path("confirmationStatus").asString()).isEqualTo("REJECTED");
        assertThat(count("agent_messages", a)).isEqualTo(2);
    }

    @Test void alreadyConfirmedReplayDoesNotCreateAnotherDecisionAfterDowngrade() throws Exception {
        Actor a = owner(); UUID proposal = proposal(a);
        call(action(a, proposal, "confirm"), null, 200); policy(a, List.of());
        call(action(a, proposal, "confirm"), null, 200);
        assertThat(eventCount(proposal, "CONFIRM")).isEqualTo(1);
    }

    @Test void validPreviewCanBeSavedAndReadAfterDowngradeWithoutNewInference() throws Exception {
        Actor a = owner(); UUID cattle = cattle(a);
        UUID preview = id(data(preview(a, cattle, png()).andExpect(status().isCreated())), "id");
        policy(a, List.of()); clearInvocations(vision, storage);
        JsonNode saved = call(as(post("/diagnoses/{id}/save", preview), a), null, 200);
        assertThat(saved.path("previewId").asString()).isEqualTo(preview.toString());
        call(as(get("/diagnoses"), a).param("cattleId", cattle.toString()), null, 200);
        call(as(post("/diagnoses/{id}/save", preview), a), null, 200);
        verifyNoInteractions(vision);
        verify(storage, times(1)).promoteTemporary(anyString(), anyString());
        assertThat(count("diagnosis_records", a)).isEqualTo(1);
    }

    @Test void expiredPreviewCannotBeSavedEvenWhenDowngraded() throws Exception {
        Actor a = owner(); UUID preview = id(data(preview(a, cattle(a), png()).andExpect(status().isCreated())), "id");
        Timestamp expiry = Timestamp.from(Instant.now().minusSeconds(1));
        jdbc.update("UPDATE diagnosis_previews SET created_at=?,expires_at=?,next_cleanup_at=? WHERE id=?",
                Timestamp.from(Instant.now().minusSeconds(60)), expiry, expiry, preview);
        policy(a, List.of()); clearInvocations(vision, storage);
        request(as(post("/diagnoses/{id}/save", preview), a), null).andExpect(status().isConflict());
        verifyNoInteractions(vision, storage);
        assertThat(count("diagnosis_records", a)).isZero();
    }

    @Test void crossTenantChecksPrecedeCommercialDenial() throws Exception {
        Actor a = owner(), stranger = owner(); UUID conversation = conversation(a), cattle = cattle(a);
        policy(a, List.of()); policy(stranger, List.of());
        request(as(post("/agent/conversations/{id}/messages", conversation), stranger), Map.of("content", "Chăm sóc"))
                .andExpect(status().isNotFound());
        request(as(post("/agent/conversations/{id}/action-drafts", conversation), stranger), Map.of("content", "Chăm sóc"))
                .andExpect(status().isNotFound());
        preview(stranger, cattle, png()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        request(as(post("/agent/conversations/{id}/messages", conversation), new Actor(stranger.token(), a.farm(), stranger.user())),
                Map.of("content", "Chăm sóc")).andExpect(status().isForbidden());
        verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void workerCannotUseOwnerToolEvenWithAiCapability() throws Exception {
        Actor owner = owner(), worker = worker(owner); UUID conversation = conversation(worker);
        request(as(post("/agent/conversations/{id}/action-proposals", conversation), worker), care(cattle(owner)))
                .andExpect(status().isForbidden());
        assertThat(count("agent_action_proposals", owner)).isZero();
    }

    @Test void workerCanUseIncludedVisionButDowngradeBlocksNewRuns() throws Exception {
        Actor owner = owner(), worker = worker(owner); UUID cattle = cattle(owner);
        preview(worker, cattle, png()).andExpect(status().isCreated());
        policy(owner, List.of()); clearInvocations(vision, storage);
        preview(worker, cattle, png()).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        verifyNoInteractions(vision, storage);
    }

    @Test void malformedImageStillFailsBeforeExternalCalls() throws Exception {
        Actor a = owner(); policy(a, List.of());
        preview(a, cattle(a), new byte[]{1, 2, 3}).andExpect(status().isBadRequest());
        verifyNoInteractions(vision, storage);
    }

    @Test void missingPolicyFailsClosedButHistoryRemainsReadable() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a), cattle = cattle(a);
        jdbc.update("UPDATE service_plans SET entitlement_policy=NULL,entitlement_policy_revision=0 WHERE is_default=true");
        request(as(post("/agent/conversations/{id}/messages", conversation), a), Map.of("content", "Chăm sóc"))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SUBSCRIPTION_POLICY_UNAVAILABLE"));
        preview(a, cattle, png()).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_POLICY_UNAVAILABLE"));
        call(as(get("/agent/conversations/{id}", conversation), a), null, 200);
        call(as(get("/diagnoses"), a), null, 200);
        verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void rateLimitingStillAppliesToCapabilityDeniedRequests() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a); policy(a, List.of());
        String ip = "ai-throttle-" + UUID.randomUUID();
        for (int i = 0; i < 20; i++) {
            request(as(post("/agent/conversations/{id}/messages", conversation), a)
                    .with(r -> { r.setRemoteAddr(ip); return r; }), Map.of("content", "Chăm sóc"))
                    .andExpect(status().isForbidden());
        }
        request(as(post("/agent/conversations/{id}/messages", conversation), a)
                .with(r -> { r.setRemoteAddr(ip); return r; }), Map.of("content", "Chăm sóc"))
                .andExpect(status().isTooManyRequests());
        verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void serviceCallsCannotBypassCapabilityWithoutTheController() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a), cattle = cattle(a); policy(a, List.of());
        authenticate(a);
        assertThatThrownBy(() -> conversations.send(a.farm(), conversation, new MessageRequest("Chăm sóc"),
                YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID()))
                .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_INCLUDED));
        assertThatThrownBy(() -> diagnosis.preview(a.farm(), cattle, new MockMultipartFile("image", "skin.png", "image/png", png()), null, AgentRetryTestFixtures.key()))
                .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_INCLUDED));
        verifyNoInteractions(planner, drafts, vision, storage);
    }

    @Test void typedProposalServiceCannotBypassCapability() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a); authenticate(a);
        var start=LocalDateTime.now().plusDays(1).withNano(0);
        var action = tools.validateStored(a.farm(), a.user(), "work_task.create",
                json.valueToTree(Map.of("title", "Kiểm tra chuồng", "scheduledAt", start.toString(),"busyUntil",start.plusMinutes(30).toString(),
                        "dueAt", LocalDateTime.now().plusDays(2).toString(), "priority", "NORMAL", "assignedMembershipId",
                        jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, a.farm(), a.user()))));
        policy(a, List.of());
        assertThatThrownBy(() -> proposals.createTyped(a.farm(), conversation, "work_task.create", action))
                .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_INCLUDED));
        assertThat(count("agent_action_proposals", a)).isZero();
    }

    @Test void admittedMessageFinishesWithoutHoldingFarmLockButNextCallIsDenied() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a);
        when(planner.plan(anyString(), anyList())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            new TransactionTemplate(transactions).executeWithoutResult(tx ->
                    jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE NOWAIT", UUID.class, a.farm()));
            policy(a, List.of());
            return advice();
        });
        call(as(post("/agent/conversations/{id}/messages", conversation), a), Map.of("content", "Chăm sóc"), 201);
        assertThat(count("agent_messages", a)).isEqualTo(2);
        request(as(post("/agent/conversations/{id}/messages", conversation), a), Map.of("content", "Chăm sóc tiếp"))
                .andExpect(status().isForbidden());
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void admittedVisionFinishesAfterDowngradeAndNextPreviewIsDenied() throws Exception {
        Actor a = owner(); UUID cattle = cattle(a);
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            policy(a, List.of());
            return result();
        });
        preview(a, cattle, png()).andExpect(status().isCreated());
        preview(a, cattle, png()).andExpect(status().isForbidden());
        assertThat(count("diagnosis_previews", a)).isEqualTo(1);
        verify(vision, times(1)).diagnose(any(byte[].class), eq("image/png"));
        verify(storage, times(1)).putTemporary(anyString(), any(byte[].class), eq("image/png"));
    }

    @Test void admittedDraftClarificationFinishesButNextInferenceIsDenied() throws Exception {
        Actor a = owner(); UUID conversation = conversation(a);
        when(drafts.plan(anyString())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            policy(a, List.of());
            return new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.MISSING_DETAILS,
                    AgentActionDraftChoice.MissingField.MULTIPLE);
        });
        call(as(post("/agent/conversations/{id}/action-drafts", conversation), a), Map.of("content", "Chăm sóc"), 201);
        request(as(post("/agent/conversations/{id}/action-drafts", conversation), a), Map.of("content", "Chăm sóc tiếp"))
                .andExpect(status().isForbidden());
        verify(drafts, times(1)).plan(anyString());
        assertThat(count("agent_messages", a)).isEqualTo(2);
    }

    @Test void admittedCareDraftProposalFinishesButNextInferenceIsDenied() throws Exception {
        admittedDraftProposalFinishes(false);
    }

    @Test void admittedTypedDraftProposalFinishesButNextInferenceIsDenied() throws Exception {
        admittedDraftProposalFinishes(true);
    }

    private void admittedDraftProposalFinishes(boolean typed) throws Exception {
        Actor a = owner(); UUID conversation = conversation(a); UUID cattle = cattle(a);
        String code = jdbc.queryForObject("SELECT code FROM cattle WHERE id=?", String.class, cattle);
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .plusDays(typed ? -1 : 1).withSecond(0).withNano(0);
        String date = at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        String prompt = typed
                ? "Ghi nhận chăm sóc bò " + cattle + " lúc " + date + " nội dung kiểm tra móng, kết quả bình thường"
                : "Bò " + code + " cần vệ sinh chuồng lúc " + date + " trong 30 phút";
        AgentActionDraftChoice choice = typed
                ? new AgentActionDraftChoice.ProposeTyped("care_record.create", new ObjectMapper().valueToTree(
                        Map.of("cattleId", cattle.toString(), "performedAt", at.toString(),
                                "content", "kiểm tra móng", "result", "bình thường")))
                : new AgentActionDraftChoice.Propose(code, "Vệ sinh chuồng", at.toString(), "NORMAL", 30);
        when(drafts.plan(anyString())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            policy(a, List.of());
            return choice;
        });
        JsonNode draft = call(as(post("/agent/conversations/{id}/action-drafts", conversation), a),
                Map.of("content", prompt), 201);
        assertThat(draft.path("kind").asString()).isEqualTo("PROPOSAL");
        UUID proposal = id(draft.path("proposal"), "proposalId");
        request(action(a, proposal, "confirm"), null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        request(as(post("/agent/conversations/{id}/action-drafts", conversation), a), Map.of("content", prompt))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
        assertThat(count("agent_action_proposals", a)).isEqualTo(1);
        assertThat(count("agent_messages", a)).isEqualTo(2);
        assertThat(count("care_schedules", a)).isZero();
        assertThat(count("care_records", a)).isZero();
        verify(drafts, times(1)).plan(anyString());
    }

    private Actor owner() throws Exception {
        String name = "aiquota_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode account = call(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; }),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201);
        Actor a = new Actor(account.path("token").asString(), id(account.at("/user/memberships/0"), "farmId"), id(account.path("user"), "id"));
        actors.add(a); return a;
    }

    private Actor worker(Actor owner) throws Exception {
        Actor a = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farm(), a.user());
        return new Actor(a.token(), owner.farm(), a.user());
    }

    private void policy(Actor a, List<String> capabilities) {
        UUID plan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default=true", UUID.class);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, a.farm());
            jdbc.update("DELETE FROM farm_entitlement_terms WHERE farm_id=?", a.farm());
            jdbc.update("""
                    INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,
                        policy_snapshot,policy_revision,policy_origin) VALUES (?,?,?,?,?,?::jsonb,1,'EXPLICIT')
                    """, UUID.randomUUID(), a.farm(), plan, Timestamp.from(Instant.now().minusSeconds(1)),
                    Timestamp.from(Instant.parse("2090-01-01T00:00:00Z")), json.writeValueAsString(
                            Map.of("schemaVersion", 1, "capabilities", capabilities, "limits", Map.of("activeCattle", 50, "workerSeats", 10))));
        });
    }

    private UUID conversation(Actor a) throws Exception { return id(call(as(post("/agent/conversations"), a), null, 201), "id"); }
    private UUID proposal(Actor a) throws Exception {
        return id(call(as(post("/agent/conversations/{id}/action-proposals", conversation(a)), a), care(cattle(a)), 201), "proposalId");
    }
    private UUID cattle(Actor a) throws Exception {
        return id(call(as(post("/cattle"), a).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", "AI-" + UUID.randomUUID(), "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                        "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                        "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201), "id");
    }
    private Map<String, Object> care(UUID cattle) {
        return Map.of("cattleId", cattle, "taskContent", "Kiểm tra sức khỏe", "scheduledAt", LocalDateTime.now().plusDays(1).withNano(0).toString(), "priority", "NORMAL","durationMinutes",30);
    }
    private MockHttpServletRequestBuilder action(Actor a, UUID proposal, String action) {
        return as(post("/agent/action-proposals/{id}/" + action, proposal), a);
    }
    private ResultActions preview(Actor a, UUID cattle, byte[] bytes) throws Exception {
        return mvc.perform(as(multipart("/diagnoses/preview").file(new MockMultipartFile("image", "skin.png", "image/png", bytes))
                .param("cattleId", cattle.toString()).header("Idempotency-Key", AgentRetryTestFixtures.key()), a));
    }
    private <B extends AbstractMockHttpServletRequestBuilder<B>> B as(B request, Actor a) {
        return request.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm())
                .with(r -> {
                    r.setRemoteAddr("ai-request-" + UUID.randomUUID());
                    if (r.getRequestURI().startsWith("/agent/conversations/")
                            && (r.getRequestURI().endsWith("/messages") || r.getRequestURI().endsWith("/action-drafts"))) {
                        r.addHeader("Idempotency-Key", AgentRetryTestFixtures.key());
                    }
                    return r;
                });
    }
    private ResultActions request(MockHttpServletRequestBuilder request, Object body) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return mvc.perform(request);
    }
    private JsonNode call(MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        return data(request(request, body).andExpect(status().is(expected)));
    }
    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).path("data");
    }
    private UUID id(JsonNode value, String name) { return UUID.fromString(value.path(name).asString()); }
    private long count(String table, Actor a) { return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Long.class, a.farm()); }
    private long eventCount(UUID proposal, String event) {
        return jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type=?", Long.class, proposal, event);
    }
    private void authenticate(Actor a) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                users.findById(a.user()).orElseThrow(), null, List.of()));
    }
    private static AgentIntent advice() { return new AgentIntent(ReplyKind.ADVICE, "none", null, null, null, null, null, null); }
    private static VisionResult result() {
        return new VisionResult(VisionResult.Label.HEALTHY, 99.1, "test-model", "HEALTHY",
                "No supported skin abnormality label", true, 8.2, "Not a clinical diagnosis");
    }
    private static byte[] png() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return bytes.toByteArray();
    }
}
