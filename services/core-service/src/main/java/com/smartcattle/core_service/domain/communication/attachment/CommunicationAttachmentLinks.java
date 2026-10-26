package com.smartcattle.core_service.domain.communication.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageRow;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageLinks;
import com.smartcattle.core_service.domain.communication.repository.FarmChatAttachmentRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CommunicationAttachmentLinks implements AttachmentMessageLinks {
    private final FarmChatAttachmentRepository chats;

    @Override public boolean supports(Purpose purpose) { return purpose==Purpose.FARM_CHAT_MESSAGE; }
    @Override public List<UUID> boundIds(Caller caller,BindingTarget target,UUID draftId) {
        requireChat(target.purpose(),draftId);return chats.boundIds(target);
    }
    @Override public List<UUID> messageIds(UUID farm,UUID attachment,Purpose purpose) {
        requireChat(purpose,null);return chats.messageIds(farm,attachment);
    }
    @Override public List<AttachmentMessageRow> messageRows(Caller caller,Purpose purpose,List<UUID> resources) {
        requireChat(purpose,null);return chats.messageRows(caller,resources);
    }
    @Override public void insertDraftConsumption(Caller caller,BindingTarget target,UUID draftId) {
        throw new AppException(ErrorCode.FORBIDDEN);
    }
    @Override public void insertLink(Caller caller,BindingTarget target,UUID draftId,Purpose origin,UUID attachment,int position) {
        requireChat(target.purpose(),draftId);requireChat(origin,null);chats.insertLink(target,attachment,position);
    }
    private void requireChat(Purpose purpose,UUID draftId) {
        if(!supports(purpose) || draftId!=null)throw new AppException(ErrorCode.FORBIDDEN);
    }
}
