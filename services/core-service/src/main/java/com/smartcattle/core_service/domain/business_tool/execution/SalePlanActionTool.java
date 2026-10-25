package com.smartcattle.core_service.domain.business_tool.execution;

import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;

import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ExecutionResult;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos;
import com.smartcattle.core_service.domain.sales.repository.SalePlanRepository;
import com.smartcattle.core_service.domain.sales.service.SalePlanService;
import jakarta.validation.Validator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Sale-plan proposals never create a transaction or capture a payment. */
@Component("agentSalePlanActionTool")
@RequiredArgsConstructor
public class SalePlanActionTool {
    private final SalePlanRepository repository;
    private final SalePlanService service;
    private final Validator validator;
    private final OperationsClock clock;

    ValidatedAction validate(UUID farmId, SalePlanDtos.CreateRequest request) {
        if (request == null || !validator.validate(request).isEmpty()
                || request.items() == null || request.items().size() > 20
                || !request.expectedSaleDate().isAfter(clock.now().toLocalDate())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent sale plan");
        }
        List<SalePlanDtos.ItemRequest> items = request.items();
        HashSet<UUID> selected = new HashSet<>();
        for (SalePlanDtos.ItemRequest item : items) {
            if (!selected.add(item.cattleId())) {
                throw new AppException(ErrorCode.INVALID_INPUT, "Duplicate cattle in sale plan");
            }
        }
        selected.stream().sorted().forEach(id -> repository.requireEligible(farmId, id));
        return new ValidatedAction(new BusinessActionCommand.SalePlan(request),
                "FARM", farmId, request);
    }

    ExecutionResult execute(UUID farmId, UUID proposalId, SalePlanDtos.CreateRequest request) {
        SalePlanDtos.Plan plan = service.create(farmId, "agent-proposal:" + proposalId, request);
        return new ExecutionResult("SALE_PLAN", plan.id(), plan.createdAt());
    }
}
