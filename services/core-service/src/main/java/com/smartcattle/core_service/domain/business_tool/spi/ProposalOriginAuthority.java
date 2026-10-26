package com.smartcattle.core_service.domain.business_tool.spi;

import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import java.util.Set;
import java.util.UUID;

/** Live source policy, not a credential or an alternative to current membership/row authorization. */
public interface ProposalOriginAuthority {
    Origin origin();
    void requireCurrent(RequesterSnapshot requester);
    boolean readable(UUID farmId);
    default Set<String> readableClients() { return Set.of(); }
}
