package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.business_tool.api.ReadToolAccessPolicy;
import com.smartcattle.core_service.domain.business_tool.api.ReadToolAccessPolicy.Descriptor;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** Central authorization gate checked before tool input validation, read execution, or clarification. */
@Service
@RequiredArgsConstructor
public class BusinessReadAuthorization {
    private final TenantAccessPolicy access;

    public FarmMembership authorizeAgentRead(UUID farmId, UUID userId, String toolName) {
        if (farmId == null || userId == null) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var descriptor = ReadToolAccessPolicy.find(toolName);
        boolean ownerOnly = descriptor.map(Descriptor::ownerOnly).orElse(false);
        FarmMembership membership = access.require(farmId, ownerOnly);
        if (!userId.equals(membership.getUser().getId())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (descriptor.isEmpty() || !descriptor.get().agentExposed()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Unknown agent tool");
        }
        return membership;
    }

    public boolean authorizeMcpList(BusinessToolDtos.Context context) {
        if (context == null || !context.scopes().contains("mcp.read")) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        FarmMembership membership = access.require(context.farmId(), false);
        if (!context.actorId().equals(membership.getUser().getId())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return membership.getFarmRole() == FarmRole.FARM_OWNER;
    }

    public FarmMembership authorizeMcpRead(BusinessToolDtos.Context context, String toolName) {
        if (context == null || !context.scopes().contains("mcp.read")
                || !ReadToolAccessPolicy.isMcpReadTool(toolName)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        Descriptor descriptor = ReadToolAccessPolicy.requireKnown(toolName);
        FarmMembership membership = access.require(context.farmId(), descriptor.ownerOnly());
        if (!context.actorId().equals(membership.getUser().getId())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return membership;
    }
}
