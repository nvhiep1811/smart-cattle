package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.dialogue.AgentActionExecutionTx;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.agent.dialogue.AgentActionProposalService;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationService;
import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SplitRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Placement;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties="APP_AGENT_ACTIONS_ENABLED=true")
@Transactional
class WorkTimeAgentAndSyncIntegrationTest extends WorkTaskTestSupport {
    @Autowired AgentActionProposalService proposals;
    @Autowired AgentConversationService conversations;
    @Autowired AgentActionExecutionTx execution;
    @Autowired BusinessActionRegistry registry;
    @Autowired FeedService feeds;
    @Autowired WorkTimeService times;
    @Autowired JsonMapper json;

    private FeedSchedule historicalSource(Fixture f) {
        UUID barn=UUID.randomUUID(),type=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,10,'ACTIVE')",barn,f.farm(),"History "+barn);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,?,'kg',1,'ACTIVE')",type,f.farm(),"History "+type);
        return as(f.owner(),()->feeds.createSchedule(f.farm(),UUID.randomUUID().toString(),json.convertValue(Map.of(
                "barnId",barn,"feedTypeId",type,"plannedQuantity",1,"scheduledTime","10:00","startDate","2026-09-01",
                "frequency","DAILY","durationMinutes",60),ScheduleRequest.class)));
    }

    @Test void agentActualUsesApprovedHistoricalOccurrenceAfterSplit() {
        var f=fixture();var a=historicalSource(f);var b=historicalSource(f);
        var round=as(f.owner(),()->times.createRound(f.farm(),"group",new RoundRequest(List.of(a.id(),b.id()),
                Map.of(a.id(),1L,b.id(),1L),LocalDate.of(2026,9,1),f.workerMember())));
        as(f.owner(),()->times.splitRound(f.farm(),round.round().id(),"split",new SplitRequest(1L,LocalDate.of(2026,9,2),List.of(
                new Placement(a.id(),2L,f.ownerMember(),LocalTime.NOON,60),
                new Placement(b.id(),2L,f.workerMember(),LocalTime.NOON,60)))));
        var payload=json.valueToTree(Map.of("barnId",a.barnId(),"feedTypeId",a.feedTypeId(),"scheduleId",a.id(),
                "occurrenceAt","2026-09-01T10:00","fedAt","2026-09-01T10:05","actualQuantity",1));
        assertThatCode(()->as(f.owner(),()->registry.validateStored(f.farm(),f.owner(),"feeding_log.create",payload))).doesNotThrowAnyException();
        assertThatCode(()->as(f.worker(),()->registry.validateStored(f.farm(),f.worker(),"feeding_log.create",payload))).doesNotThrowAnyException();
        var wrongClock=json.valueToTree(Map.of("barnId",a.barnId(),"feedTypeId",a.feedTypeId(),"scheduleId",a.id(),
                "occurrenceAt","2026-09-01T12:00","fedAt","2026-09-01T12:05","actualQuantity",1));
        assertThatThrownBy(()->as(f.worker(),()->registry.validateStored(f.farm(),f.worker(),"feeding_log.create",wrongClock)))
                .isInstanceOfSatisfying(AppException.class,failure->assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        var proposal=as(f.owner(),()->proposals.createTyped(f.farm(),conversations.create(f.farm()).id(),"feeding_log.create",
                registry.validateStored(f.farm(),f.owner(),"feeding_log.create",payload)));
        as(f.owner(),()->proposals.confirm(f.farm(),proposal.proposalId()));
        as(f.owner(),()->execution.execute(f.farm(),proposal.proposalId()));
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=? and schedule_id=? and occurrence_at='2026-09-01 10:00'",Integer.class,f.farm(),a.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select assigned_membership_id from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at='2026-09-01 10:00'",UUID.class,f.farm(),a.id())).isEqualTo(f.workerMember());
    }

    private UUID proposal(Fixture f) {
        UUID barn=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Agent time',10,'ACTIVE')",barn,f.farm());
        UUID cattle=UUID.randomUUID();
        jdbc.update("insert into cattle(id,farm_id,barn_id,code,breed,sex,estimated_age_months) values (?,?,?,'Agent fixture','Fixture','FEMALE',12)",cattle,f.farm(),barn);
        jdbc.update("insert into cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) values (?,?,?,'Fixture','2026-01-01',1,100,'Healthy',?)",UUID.randomUUID(),f.farm(),cattle,f.owner());
        return as(f.owner(),()->{
            var conversation=conversations.create(f.farm());
            return proposals.create(f.farm(),conversation.id(),new CreateRequest(barn,null,"Inspect barn",
                    LocalDateTime.of(2090,1,2,8,0),Priority.NORMAL,f.workerMember(),30)).proposalId();
        });
    }

    @Test void agentConfirmRaceDeniedAtExecutionWithoutCreatingSchedule() {
        var f=fixture();UUID id=proposal(f);
        as(f.owner(),()->proposals.confirm(f.farm(),id));
        create(f); // A different command takes the suggested window after confirmation.
        assertThatThrownBy(()->as(f.owner(),()->execution.execute(f.farm(),id)))
                .isInstanceOf(WorkTimeConflictException.class);
        assertThat(jdbc.queryForObject("select count(*) from care_schedules where farm_id=?",Integer.class,f.farm())).isZero();
        assertThat(jdbc.queryForObject("select execution_status from agent_action_proposals where id=?",String.class,id)).isEqualTo("NOT_EXECUTED");
    }

    @Test void legacyPendingProposalIsReadableButCannotConfirmWithoutTiming() {
        var f=fixture();UUID id=legacyTimingFixture(proposal(f),false);
        assertThat(as(f.owner(),()->proposals.get(f.farm(),id)).proposalId()).isEqualTo(id);
        assertThatThrownBy(()->as(f.owner(),()->proposals.confirm(f.farm(),id)))
                .isInstanceOfSatisfying(AppException.class,e->{
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(e.getMessage()).contains("durationMinutes","recreate");
                });
    }

    @Test void legacyConfirmedProposalCannotExecuteWithoutTiming() {
        var f=fixture();UUID id=proposal(f);
        as(f.owner(),()->proposals.confirm(f.farm(),id));
        UUID legacyId=legacyTimingFixture(id,false);
        assertThatThrownBy(()->as(f.owner(),()->execution.execute(f.farm(),legacyId)))
                .isInstanceOfSatisfying(AppException.class,e->assertThat(e.getMessage()).contains("durationMinutes"));
        assertThat(jdbc.queryForObject("select count(*) from care_schedules where farm_id=?",Integer.class,f.farm())).isZero();
    }

    @Test void succeededLegacyReplayDoesNotRevalidateTimingOrCreateAgain() {
        var f=fixture();UUID id=proposal(f);
        as(f.owner(),()->proposals.confirm(f.farm(),id));
        var original=as(f.owner(),()->execution.execute(f.farm(),id));
        UUID legacyId=legacyTimingFixture(id,true);
        var replay=as(f.owner(),()->execution.execute(f.farm(),legacyId));
        assertThat(replay.executionResult()).isEqualTo(original.executionResult());
        assertThat(jdbc.queryForObject("select count(*) from care_schedules where farm_id=?",Integer.class,f.farm())).isEqualTo(1);
    }

    /** Insert historical state directly; never disable immutability or rewrite a modern proposal. */
    private UUID legacyTimingFixture(UUID sourceId,boolean expired) {
        UUID legacyId=UUID.randomUUID();
        assertThat(jdbc.update("""
                INSERT INTO agent_action_proposals
                    (id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,
                     confirmation_status,execution_status,created_at,expires_at,decided_at,result_resource_id,executed_at)
                SELECT ?,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,
                       proposed_changes-'durationMinutes',confirmation_status,execution_status,created_at,
                       CASE WHEN ? THEN now()-interval '1 day' ELSE expires_at END,
                       decided_at,result_resource_id,executed_at
                FROM agent_action_proposals WHERE id=? AND origin='INTERNAL_AGENT'
                """,legacyId,expired,sourceId)).isEqualTo(1);
        return legacyId;
    }
}
