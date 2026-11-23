package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalAuthorizationRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class DelegatedProposalPolicyIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired DelegatedProposalAuthorizationRepository rights;
    @Autowired ActionPayloadCodec input;
    RequesterSnapshot requester;
    UUID barn, cattle, feedType;

    @BeforeEach void workerAndTargets() throws Exception {
        Actor account = owner();
        UUID member = UUID.randomUUID(), ownConversation = UUID.randomUUID();
        long version = (long) Integer.MAX_VALUE + 10;
        jdbc.update("UPDATE users SET token_version=? WHERE id=?", version, account.user());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status,version) VALUES (?,?,?,'FIELD_WORKER','ACTIVE',7)",
                member, actor.farm(), account.user());
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)", ownConversation, actor.farm(), account.user());
        requester = new RequesterSnapshot(Origin.INTERNAL_AGENT, actor.farm(), account.user(), member, 7, version, ownConversation, null, null);
        barn = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", barn, actor.farm(), "Scope " + barn);
        cattle = UUID.fromString(call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", "DS-" + UUID.randomUUID().toString().substring(0,8), "breed", "Brahman", "sex", "FEMALE",
                        "source", "Synthetic delegated fixture",
                        "birthDate", LocalDate.now().minusYears(2).toString(), "entryDate", LocalDate.now().minusDays(7).toString(),
                        "purchasePrice", 9000000, "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString());
        feedType = UUID.randomUUID();
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status) VALUES (?,?,?,'kg',12000,'ACTIVE')", feedType, actor.farm(), "Scope feed " + feedType);
    }

    @Test void freshAuthorityPreservesLongVersionsAndDeniesRevocationOrForeignConversation() {
        assertThatCode(() -> rights.requireCurrent(requester)).doesNotThrowAnyException();
        jdbc.update("UPDATE farm_memberships SET version=version+1 WHERE id=?", requester.membershipId());
        denied(() -> rights.requireCurrent(requester), ErrorCode.FORBIDDEN);
        jdbc.update("UPDATE farm_memberships SET version=7,status='DISABLED' WHERE id=?", requester.membershipId());
        denied(() -> rights.requireCurrent(requester), ErrorCode.FORBIDDEN);
    }

    @Test void allEightRequestShapesUseOnlyVisibleTargetsAndNoDomainWrites() {
        for (String tool : List.of("care_schedule", "feeding_schedule", "vaccination_schedule", "work_task", "sale_plan",
                "care_record", "feeding_log", "vaccination_record")) {
            var command = input.parseStored(tool + ".create", json.valueToTree(arguments(tool)));
            assertThatCode(() -> rights.requireScope(requester, command)).as(tool).doesNotThrowAnyException();
        }
        for (String table : List.of("care_schedules", "feeding_schedules", "vaccination_schedules", "work_tasks", "sale_plans", "care_records", "daily_feed_logs", "vaccination_records")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Integer.class, actor.farm())).as(table).isZero();
        }
    }

    @Test void planningCannotAssignAnotherMembershipAndForeignTargetsAreOpaque() {
        var work = json.valueToTree(arguments("work_task")).deepCopy();
        ((ObjectNode) work).put("assignedMembershipId", UUID.randomUUID().toString());
        denied(() -> rights.requireScope(requester, input.parseStored("work_task.create", work)), ErrorCode.FORBIDDEN);
        var foreign = json.createObjectNode().put("barnId", UUID.randomUUID().toString()).put("taskContent", "Inspect");
        denied(() -> rights.requireScope(requester, input.parseStored("care_schedule.create", foreign)), ErrorCode.RESOURCE_NOT_FOUND);
        RequesterSnapshot forged = new RequesterSnapshot(Origin.INTERNAL_AGENT, requester.farmId(), requester.userId(),
                requester.membershipId(), 7, requester.tokenVersion(), conversation, null, null);
        denied(() -> rights.requireCurrent(forged), ErrorCode.FORBIDDEN);
    }

    @Test void actualScopeRequiresWorkersCurrentScheduleAssignmentNotOwnersBroaderRights() {
        UUID schedule = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,status,assigned_membership_id,created_by)
                VALUES (?,?,?,'Fixture',localtimestamp,'NORMAL','PLANNED',?,?)
                """, schedule, actor.farm(), barn, requester.membershipId(), actor.user());
        var args = json.createObjectNode().put("barnId", barn.toString()).put("scheduleId", schedule.toString());
        var command = input.parseStored("care_record.create", args);
        assertThatCode(() -> rights.requireScope(requester, command)).doesNotThrowAnyException();
        jdbc.update("UPDATE care_schedules SET assigned_membership_id=NULL WHERE id=?", schedule);
        denied(() -> rights.requireScope(requester, command), ErrorCode.RESOURCE_NOT_FOUND);
    }

    private Map<String, Object> arguments(String tool) {
        return switch (tool) {
            case "care_schedule" -> Map.of("barnId", barn, "taskContent", "Inspect", "assignedMembershipId", requester.membershipId());
            case "feeding_schedule" -> Map.of("barnId", barn, "feedTypeId", feedType);
            case "vaccination_schedule" -> Map.of("cattleIds", List.of(cattle));
            case "work_task" -> Map.of("assignedMembershipId", requester.membershipId());
            case "sale_plan" -> Map.of("items", List.of(Map.of("cattleId", cattle, "expectedPricePerKg", 12345)));
            case "care_record" -> Map.of("cattleId", cattle);
            case "feeding_log" -> Map.of("barnId", barn, "feedTypeId", feedType);
            case "vaccination_record" -> Map.of("cattleId", cattle);
            default -> throw new IllegalArgumentException();
        };
    }
    private void denied(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(code));
    }
}
