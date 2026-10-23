package com.smartcattle.core_service.domain.support.service;

import com.smartcattle.core_service.domain.support.exception.SupportTicketNotFoundException;
import com.smartcattle.core_service.domain.support.repository.SupportTicketRepository;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Summary;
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
    private final SupportTicketRepository tickets;
    private final SupportTicketAttachmentService attachmentDetails;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Summary> list(UUID farm, Status status, int page, int size) {
        PageResponse.validate(page, size);
        return PageResponse.of(tickets.listAdmin(farm, status, size, (long) page * size),
                page, size, tickets.countAdmin(farm, status));
    }

    @Transactional(readOnly = true)
    public Detail get(UUID id) {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null || !(authentication.getPrincipal() instanceof User actor)) throw new AppException(ErrorCode.FORBIDDEN);
        Detail ticket=tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new);
        return attachmentDetails.detail(ticket,new Caller(actor.getId(),ticket.farmId(),AccessChannel.ADMIN));
    }
}
