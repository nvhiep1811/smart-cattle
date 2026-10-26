package com.smartcattle.core_service.domain.communication.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageAccess;
import com.smartcattle.core_service.domain.communication.repository.FarmChatRepository;
import com.smartcattle.core_service.domain.communication.repository.FarmChatAttachmentRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CommunicationAttachmentAuthorizer implements AttachmentMessageAccess {
    private final FarmChatRepository chats;
    private final FarmChatAttachmentRepository files;

    @Override public boolean supports(Purpose purpose) { return purpose==Purpose.FARM_CHAT_MESSAGE; }

    @Override public UUID farm(Purpose purpose,UUID parent) {
        requireChat(purpose);
        return files.findFarm(parent)
                .stream().findFirst().orElseThrow(this::notFound);
    }

    @Override public void authorizeParent(Caller caller,Scope scope,boolean write) {
        requireChat(scope.purpose());
        UUID membership = chats.findActiveMembership(scope.farmId(), scope.uploaderId()).orElseThrow(this::notFound);
        if (chats.findMine(scope.farmId(), membership, scope.parentId()).isEmpty()) throw notFound();
        chats.lockMine(scope.farmId(), scope.parentId(), membership);
    }
    @Override public void authorizeBinding(Caller caller,BindingTarget target,UUID draftId) {
        requireChat(target.purpose());
        if(draftId!=null || !files.ownsMessage(target,caller.userId()))throw notFound();
    }
    private void requireChat(Purpose purpose) {
        if(!supports(purpose))throw new AppException(ErrorCode.FORBIDDEN);
    }
    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND); }
}
