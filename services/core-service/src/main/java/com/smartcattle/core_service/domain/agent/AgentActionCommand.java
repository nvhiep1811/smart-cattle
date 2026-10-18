package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.care.CareDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos;

/** The closed set of proposal payloads. A model-supplied class or method name is never dispatched. */
public sealed interface AgentActionCommand permits AgentActionCommand.CareSchedule,
        AgentActionCommand.FeedingSchedule, AgentActionCommand.VaccinationSchedule,
        AgentActionCommand.WorkTask, AgentActionCommand.SalePlan,
        AgentActionCommand.FeedingLog, AgentActionCommand.CareRecord,
        AgentActionCommand.VaccinationRecord, AgentActionCommand.GrowthRecord, AgentActionCommand.CattleMovement {
    Object payload();

    record CareSchedule(CreateRequest payload) implements AgentActionCommand { }
    record FeedingSchedule(FeedDtos.ScheduleRequest payload) implements AgentActionCommand { }
    record VaccinationSchedule(VaccinationDtos.ScheduleRequest payload) implements AgentActionCommand { }
    record WorkTask(WorkTaskDtos.CreateRequest payload) implements AgentActionCommand { }
    record SalePlan(SalePlanDtos.CreateRequest payload) implements AgentActionCommand { }
    record FeedingLog(FeedDtos.LogRequest payload) implements AgentActionCommand { }
    record CareRecord(CareDtos.RecordRequest payload) implements AgentActionCommand { }
    record VaccinationRecord(VaccinationDtos.RecordRequest payload) implements AgentActionCommand { }
    record GrowthRecord(CattleActionProposalDtos.Growth payload) implements AgentActionCommand { }
    record CattleMovement(CattleActionProposalDtos.Movement payload) implements AgentActionCommand { }
}
