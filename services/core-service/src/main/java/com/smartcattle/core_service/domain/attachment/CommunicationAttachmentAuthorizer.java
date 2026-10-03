package com.smartcattle.core_service.domain.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Scope;
import com.smartcattle.core_service.domain.communication.FarmChatRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CommunicationAttachmentAuthorizer {
    private final JdbcTemplate jdbc;
    private final FarmChatRepository chats;

    UUID farm(UUID parent) {
        return jdbc.query("SELECT farm_id FROM farm_chat_conversations WHERE id=?", (row, number) -> row.getObject(1, UUID.class), parent)
                .stream().findFirst().orElseThrow(this::notFound);
    }

    void authorize(Scope scope) {
        UUID membership = chats.findActiveMembership(scope.farmId(), scope.uploaderId()).orElseThrow(this::notFound);
        if (chats.findMine(scope.farmId(), membership, scope.parentId()).isEmpty()) throw notFound();
        chats.lockMine(scope.farmId(), scope.parentId(), membership);
    }
    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND); }
}
