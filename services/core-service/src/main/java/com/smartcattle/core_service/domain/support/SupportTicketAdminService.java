package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.AdminFilter;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Event;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Stats;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Summary;
import java.time.Instant;
import java.util.List;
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
    private static final int MAX_QUERY_LENGTH = 100;
    private final SupportTicketRepository tickets;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Summary> list(AdminFilter filter, int page, int size) {
        PageResponse.validate(page, size);
        validate(filter.closedFrom(), filter.closedTo());
        if (filter.query() != null && (filter.query().length() > MAX_QUERY_LENGTH || filter.query().indexOf('\0') >= 0)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Search text is too long");
        }
        return PageResponse.of(tickets.listAdmin(filter, size, (long) page * size),
                page, size, tickets.countAdmin(filter));
    }

    @Transactional(readOnly = true)
    public Detail get(UUID id) {
        return tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Stats stats(UUID farm, Instant from, Instant to) {
        validate(from, to);
        return tickets.stats(farm, from, to);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Event> events(UUID id) {
        tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new);
        return tickets.events(id);
    }

    private static void validate(Instant from, Instant to) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "closedFrom must be before closedTo");
        }
    }
}
