package com.smartcattle.core_service.domain.support.service;

import com.smartcattle.core_service.domain.support.exception.SupportTicketNotFoundException;
import com.smartcattle.core_service.domain.support.repository.SupportTicketRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Summary;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.AdminFilter;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Event;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Stats;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.springframework.security.core.context.SecurityContextHolder;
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
    private final SupportTicketAttachmentService attachmentDetails;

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
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null || !(authentication.getPrincipal() instanceof User actor)) throw new AppException(ErrorCode.FORBIDDEN);
        Detail ticket=tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new);
        return attachmentDetails.detail(ticket,new Caller(actor.getId(),ticket.farmId(),AccessChannel.ADMIN));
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
