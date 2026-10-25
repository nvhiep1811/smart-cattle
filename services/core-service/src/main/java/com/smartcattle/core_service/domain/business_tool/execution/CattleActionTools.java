package com.smartcattle.core_service.domain.business_tool.execution;

import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;
import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ExecutionResult;
import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;
import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads.Basis;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnStatus;
import com.smartcattle.core_service.domain.catalog.repository.CatalogRepository;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import jakarta.validation.Validator;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Narrow SELF adapters. Eligibility/basis and domain execution share the existing farm lock. */
@Component("agentCattleActionTools")
@RequiredArgsConstructor
public class CattleActionTools {
    private final FarmCommandGuard guard;
    private final CattleRepository cattle;
    private final CatalogRepository catalogs;
    private final CattleService service;
    private final Validator validator;
    private final OperationsClock clock;

    ValidatedAction validateGrowth(UUID farm, CattleActionPayloads.Growth request) {
        valid(request);
        // Structural constraints mirror the domain DTO; time is checked using the business clock, not JVM zone.
        guard.lock(farm, false);
        var current = active(farm, request.cattleId());
        if (request.measuredAt().isAfter(clock.now()) || request.measuredAt().toLocalDate().isBefore(current.entryDate()))
            throw invalid();
        return action(new BusinessActionCommand.GrowthRecord(request), current, null, null);
    }

    ValidatedAction validateMovement(UUID farm, CattleActionPayloads.Movement request) {
        valid(request);
        guard.lock(farm, true);
        var current = active(farm, request.cattleId());
        if (request.movedAt().isAfter(clock.now()) || request.movedAt().toLocalDate().isBefore(current.entryDate()))
            throw invalid();
        var previous = cattle.lastMovement(farm, request.cattleId());
        if (previous != null && request.movedAt().isBefore(previous)) throw invalid();
        if (Objects.equals(current.barnId(), request.toBarnId())) throw conflict();
        var destination = catalogs.barn(farm, request.toBarnId());
        if (destination.status() != BarnStatus.ACTIVE || destination.occupancy() >= destination.capacity()) throw conflict();
        return action(new BusinessActionCommand.CattleMovement(request), current, current.barnId(),
                cattle.movementCount(farm, request.cattleId()));
    }

    private ValidatedAction action(BusinessActionCommand command, CattleResponse current, UUID from, Long movements) {
        var basis = new Basis(1, current.id(), current.code(), current.status().name(), current.entryDate(), from, movements);
        return new ValidatedAction(command, "CATTLE", current.id(), CattleActionPayloads.preview(command, basis), basis);
    }

    private CattleResponse active(UUID farm, UUID id) {
        var current = cattle.get(farm, id);
        if (current.status() != Status.ACTIVE) throw conflict();
        return current;
    }

    ExecutionResult executeGrowth(UUID farm, UUID proposal, CattleActionPayloads.Growth request) {
        var created = service.addGrowth(farm, request.cattleId(), "agent-proposal:" + proposal, request.request());
        return new ExecutionResult("GROWTH_RECORD", created.id(), created.createdAt());
    }

    ExecutionResult executeMovement(UUID farm, UUID proposal, CattleActionPayloads.Movement request) {
        var created = service.move(farm, request.cattleId(), "agent-proposal:" + proposal, request.request());
        return new ExecutionResult("CATTLE_MOVEMENT", created.id(), created.createdAt());
    }

    private void valid(Object request) {
        if (request == null || !validator.validate(request).isEmpty()) throw invalid();
    }
    private AppException invalid() { return new AppException(ErrorCode.INVALID_INPUT, "Invalid recorded cattle observation"); }
    private AppException conflict() { return new AppException(ErrorCode.CONFLICT, "Cattle or destination is no longer eligible"); }
}
