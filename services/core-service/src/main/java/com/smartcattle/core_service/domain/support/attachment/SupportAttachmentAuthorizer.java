package com.smartcattle.core_service.domain.support.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageAccess;
import com.smartcattle.core_service.domain.support.repository.SupportConversationRepository;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.repository.SupportTicketRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketWorkflowRepository;
import com.smartcattle.core_service.domain.support.repository.SupportConversationAttachmentRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketAttachmentRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SupportAttachmentAuthorizer implements AttachmentMessageAccess {
    private final SupportConversationRepository conversations;
    private final SupportTicketRepository tickets;
    private final SupportTicketWorkflowRepository workflow;
    private final SupportConversationAttachmentRepository conversationFiles;
    private final SupportTicketAttachmentRepository ticketFiles;

    @Override public boolean supports(Purpose purpose) {
        return purpose==Purpose.SUPPORT_CONVERSATION_MESSAGE || purpose==Purpose.SUPPORT_TICKET_MESSAGE;
    }

    @Override public UUID farm(Purpose purpose, UUID parent) {
        var farms = switch (purpose) {
            case SUPPORT_CONVERSATION_MESSAGE -> conversationFiles.findFarm(parent);
            case SUPPORT_TICKET_MESSAGE -> ticketFiles.findFarm(parent);
            default -> throw new AppException(ErrorCode.FORBIDDEN);
        };
        return farms.stream().findFirst().orElseThrow(this::notFound);
    }

    @Override public void authorizeParent(Caller caller, Scope scope, boolean write) {
        boolean admin = caller.channel() == AccessChannel.ADMIN;
        if (scope.purpose() == Purpose.SUPPORT_CONVERSATION_MESSAGE) {
            if (admin) {
                if (conversations.findAdmin(scope.parentId()).isEmpty()) throw notFound();
                conversations.lockAdmin(scope.parentId());
            } else {
                if (conversations.findMine(scope.farmId(), caller.userId(), scope.parentId()).isEmpty()) throw notFound();
                conversations.lockMine(scope.parentId(), scope.farmId(), caller.userId());
            }
        } else if (scope.purpose() == Purpose.SUPPORT_TICKET_MESSAGE) {
            if (admin ? tickets.findAdmin(scope.parentId()).isEmpty()
                    : tickets.findMine(scope.farmId(), caller.userId(), scope.parentId()).isEmpty()) throw notFound();
            var state = admin ? workflow.lockAdmin(scope.parentId()) : workflow.lockMine(scope.parentId(), scope.farmId(), caller.userId());
            if (write && (state.status() == Status.CLOSED || (!admin && state.status() == Status.RESOLVED))) {
                throw new AppException(ErrorCode.CONFLICT, "Ticket cannot accept this reply; reopen it first");
            }
        } else {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }
    @Override public void authorizeBinding(Caller caller,BindingTarget target,UUID draftId) {
        boolean owned=switch(target.purpose()) {
            case SUPPORT_CONVERSATION_MESSAGE -> conversationFiles.ownsMessage(target,caller.userId(),draftId);
            case SUPPORT_TICKET_MESSAGE -> ticketFiles.ownsMessage(target,caller.userId(),draftId);
            default -> throw new AppException(ErrorCode.FORBIDDEN);
        };
        if(!owned)throw notFound();
    }
    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND); }
}
