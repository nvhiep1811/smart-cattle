package com.smartcattle.core_service.domain.support.service;

import com.smartcattle.core_service.domain.support.repository.SupportTicketWorkflowRepository;

import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Detail contains only the actual opening's files, never those of the latest reply. */
@Service
@RequiredArgsConstructor
public class SupportTicketAttachmentService {
    private final SupportTicketWorkflowRepository workflow;
    private final AttachmentBindings bindings;

    @Transactional(propagation=Propagation.MANDATORY)
    public Detail detail(Detail ticket,Caller caller) {
        var opening=workflow.findOpeningMessageIds(ticket.id());
        // Also revalidate live actor access on text-only details; the caller already scoped the parent.
        var files=bindings.listForResources(caller,Purpose.SUPPORT_TICKET_MESSAGE,opening);
        return ticket.withAttachments(opening.isEmpty()?List.of():files.get(opening.getFirst()));
    }
}
