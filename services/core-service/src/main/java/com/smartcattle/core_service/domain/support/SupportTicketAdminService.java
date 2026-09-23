package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Summary;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class SupportTicketAdminService {
    private final SupportTicketRepository tickets;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Summary> list(UUID farm, Status status, int page, int size) {
        PageResponse.validate(page, size);
        return PageResponse.of(tickets.listAdmin(farm, status, size, (long) page * size),
                page, size, tickets.countAdmin(farm, status));
    }

    @Transactional(readOnly = true)
    public Detail get(UUID id) {
        return tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new);
    }
}
