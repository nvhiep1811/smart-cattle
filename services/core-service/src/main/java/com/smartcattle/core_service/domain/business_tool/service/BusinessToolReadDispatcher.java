package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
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
    private final TenantAccessPolicy access;
    private final BusinessReadOperations reads;
    public List<Definition> list(Context context) {
        boolean owner = authorize(context, false);
        return catalog.readDefinitions().stream().filter(definition -> !definition.ownerOnly() || owner).toList();
    }
    public BusinessReadOperations.Result read(Context context, String name, JsonNode arguments) {
        Definition definition = catalog.read(name);
        authorize(context, definition.ownerOnly());
        var intent = inputs.read(definition, arguments);
        return outputs.project(reads.read(context.farmId(), intent));
    }
    private boolean authorize(Context context, boolean ownerOnly) {
        if (context == null || !context.scopes().contains("mcp.read")) throw new AppException(ErrorCode.FORBIDDEN);
        var membership = access.require(context.farmId(), ownerOnly);
        if (!context.actorId().equals(membership.getUser().getId())) throw new AppException(ErrorCode.FORBIDDEN);
        return membership.getFarmRole() == FarmRole.FARM_OWNER;
    }
}
