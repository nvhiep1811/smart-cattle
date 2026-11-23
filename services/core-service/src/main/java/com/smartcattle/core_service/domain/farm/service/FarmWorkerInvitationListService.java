package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.farm.dto.ExistingWorkerInvitationDtos.Outgoing;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerInvitationRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Read-only recovery/discovery, separate from invitation issuance and consent commands. */
@Service
@RequiredArgsConstructor
public class FarmWorkerInvitationListService {
    private final TenantAccessPolicy access;
    private final FarmWorkerInvitationRepository invitations;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Outgoing> list(UUID farmId, int page, int size) {
        access.require(farmId, true);
        PageResponse.validate(page, size);
        return PageResponse.of(invitations.listOutgoing(farmId, Instant.now(), size, (long) page * size),
                page, size, invitations.countOutgoing(farmId));
    }
}
