package com.smartcattle.core_service.domain.business_tool.api;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;
import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.operations.care.CareDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos;

/** The closed set of proposal payloads. A model-supplied class or method name is never dispatched. */
public sealed interface BusinessActionCommand permits BusinessActionCommand.CareSchedule,
        BusinessActionCommand.FeedingSchedule, BusinessActionCommand.VaccinationSchedule,
        BusinessActionCommand.WorkTask, BusinessActionCommand.SalePlan,
        BusinessActionCommand.FeedingLog, BusinessActionCommand.CareRecord,
        BusinessActionCommand.VaccinationRecord, BusinessActionCommand.GrowthRecord, BusinessActionCommand.CattleMovement {
    Object payload();

    record CareSchedule(CreateRequest payload) implements BusinessActionCommand { }
    record FeedingSchedule(FeedDtos.ScheduleRequest payload) implements BusinessActionCommand { }
    record VaccinationSchedule(VaccinationDtos.ScheduleRequest payload) implements BusinessActionCommand { }
    record WorkTask(WorkTaskDtos.CreateRequest payload) implements BusinessActionCommand { }
    record SalePlan(SalePlanDtos.CreateRequest payload) implements BusinessActionCommand { }
    record FeedingLog(FeedDtos.LogRequest payload) implements BusinessActionCommand { }
    record CareRecord(CareDtos.RecordRequest payload) implements BusinessActionCommand { }
    record VaccinationRecord(VaccinationDtos.RecordRequest payload) implements BusinessActionCommand { }
    record GrowthRecord(CattleActionPayloads.Growth payload) implements BusinessActionCommand { }
    record CattleMovement(CattleActionPayloads.Movement payload) implements BusinessActionCommand { }
}
