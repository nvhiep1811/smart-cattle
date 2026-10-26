package com.smartcattle.core_service.domain.business_tool.api;

import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.ApprovalMode;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Stored;
import java.util.Optional;
import java.util.UUID;

/** Read/locking projections for source adapters; no insert, decision or execution methods. */
public interface DelegatedProposalLookup {
    Optional<ApprovalMode> mcpMode(Context context, String tool, UUID key);
    Optional<UUID> mcpId(Context context, UUID id);
    Stored find(UUID farm, UUID proposal, boolean lock);
    RequesterSnapshot requester(UUID id);
}
