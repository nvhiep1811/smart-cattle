package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;

import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.List;

/** Transport-free read adapter over the exact business operations already used by the Agent. */
@Service @RequiredArgsConstructor
public class BusinessToolReadDispatcher {
    private final BusinessToolCatalog catalog;
    private final BusinessToolInputPolicy inputs;
    private final BusinessToolOutputPolicy outputs;
    private final BusinessReadAuthorization authorization;
    private final BusinessReadOperations reads;
    public List<Definition> list(Context context) {
        boolean owner = authorization.authorizeMcpList(context);
        return catalog.readDefinitions().stream()
                .filter(definition -> (!definition.ownerOnly() || owner) && context.scopes().contains(definition.requiredScope()))
                .toList();
    }
    public BusinessReadOperations.Result read(Context context, String name, JsonNode arguments) {
        Definition definition = catalog.read(name);
        authorization.authorizeMcpRead(context, definition);
        var intent = inputs.read(definition, arguments);
        try {
            return outputs.project(reads.read(context.farmId(), intent));
        } catch (CattleNotFoundException | OperationsNotFoundException missing) {
            // These are plain RuntimeExceptions; without this the MCP adapter reports a missing record as "service unavailable".
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }
}
