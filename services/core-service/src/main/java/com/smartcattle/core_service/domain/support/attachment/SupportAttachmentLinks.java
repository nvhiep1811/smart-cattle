package com.smartcattle.core_service.domain.support.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageRow;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageLinks;
import com.smartcattle.core_service.domain.support.repository.SupportConversationAttachmentRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketAttachmentRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Support owns message ACL queries and link tables; never manipulates attachment manifests. */
@Component
@RequiredArgsConstructor
public class SupportAttachmentLinks implements AttachmentMessageLinks {
    private final SupportConversationAttachmentRepository conversations;
    private final SupportTicketAttachmentRepository tickets;

    @Override public boolean supports(Purpose purpose) {
        return purpose==Purpose.SUPPORT_CONVERSATION_MESSAGE || purpose==Purpose.SUPPORT_TICKET_MESSAGE;
    }
    @Override public List<UUID> boundIds(Caller caller,BindingTarget target,UUID draftId) {
        return ticket(target.purpose())?tickets.boundIds(target,draftId):conversations.boundIds(target,draftId);
    }
    @Override public List<UUID> messageIds(UUID farm,UUID attachment,Purpose purpose) {
        return ticket(purpose)?tickets.messageIds(farm,attachment):conversations.messageIds(farm,attachment);
    }
    @Override public List<AttachmentMessageRow> messageRows(Caller caller,Purpose purpose,List<UUID> resources) {
        return ticket(purpose)?tickets.messageRows(caller,resources):conversations.messageRows(caller,resources);
    }
    @Override public void insertDraftConsumption(Caller caller,BindingTarget target,UUID draftId) {
        if(ticket(target.purpose()))tickets.insertDraftConsumption(target,caller.userId(),draftId);
        else conversations.insertDraftConsumption(target,caller.userId(),draftId);
    }
    @Override public void insertLink(Caller caller,BindingTarget target,UUID draftId,Purpose origin,UUID attachment,int position) {
        if(ticket(target.purpose()))tickets.insertLink(target,caller.userId(),attachment,origin,draftId,position);
        else conversations.insertLink(target,caller.userId(),attachment,origin,draftId,position);
    }
    private boolean ticket(Purpose purpose) {
        if(purpose==Purpose.SUPPORT_TICKET_MESSAGE)return true;
        if(purpose==Purpose.SUPPORT_CONVERSATION_MESSAGE)return false;
        throw new AppException(ErrorCode.FORBIDDEN);
    }
}
