package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationTitleRequest;
import com.smartcattle.core_service.domain.agent.dialogue.AgentActionProposalService;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationService;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand.CareSchedule;
import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=OFF", "APP_AGENT_ACTIONS_ENABLED=true"})
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmAgentLifecycleIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired AgentConversationService conversations;
    @Autowired AgentActionProposalService proposals;
    @Autowired BusinessActionRegistry registry;
    @Autowired OperationsClock clock;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    private UUID farm, conversation, cattle;
    private User owner;
    private ServletRequestAttributes request;

    @BeforeEach void fixture() {
        String name = "agent_life_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("fixture-only").build());
        farm = UUID.randomUUID(); conversation = UUID.randomUUID(); cattle = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Agent lifecycle fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", UUID.randomUUID(), farm, owner.getId());
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)", conversation, farm, owner.getId());
        jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,'Fixture','Brahman','FEMALE',DATE '2024-01-01')", cattle, farm);
        jdbc.update("""
                INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by)
                VALUES (?,?,?,'Fixture',DATE '2026-01-01',1000,250,'Normal',?)
                """, UUID.randomUUID(), farm, cattle, owner.getId());
        EntitlementTestFixtures.setFreeAccountPolicy(jdbc, owner.getId(), """
                {"schemaVersion":3,"capabilities":["AI_AGENT"],
                  "limits":{"activeCattle":50,"workerSeats":1,"aiAgentMonthly":31,"aiVisionMonthly":0}}
                """);
        request = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(request);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); request.requestCompleted();
    }

    @Test void suspendedFarmCannotStartNewAgentConversationEvenWithQuotaOff() {
        suspend();
        restricted(() -> conversations.create(farm));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_conversations WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void suspendedFarmCannotCreateManualActionProposal() {
        suspend();
        restricted(() -> proposals.create(farm, conversation, command()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void suspendedFarmCannotBypassManualProposalAdmissionThroughTypedEntryPoint() {
        var action = registry.validateCommand(farm, owner.getId(), "care_schedule.create", new CareSchedule(command()));
        suspend();
        restricted(() -> proposals.createTyped(farm, conversation, "care_schedule.create", action));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void freeAccountCanReadHistoryAndRenameOwnedConversation() {
        assertThat(conversations.get(farm, conversation).id()).isEqualTo(conversation);
        assertThat(conversations.rename(farm, conversation, new ConversationTitleRequest("Farm history")).title()).isEqualTo("Farm history");
    }

    @Test void freeAccountAllowsConversationAndProposalButDoesNotExecuteBusinessAction() {
        assertThat(conversations.create(farm).id()).isNotNull();
        assertThat(proposals.create(farm, conversation, command()).proposalId()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    private CreateRequest command() {
        return new CreateRequest(null, cattle, "Inspect skin", clock.now().plusDays(1).withNano(0), Priority.NORMAL, null, 30);
    }

    private void suspend() {
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
    }

    private void restricted(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }
}
