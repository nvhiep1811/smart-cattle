package com.smartcattle.core_service.domain.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.AccessChannel;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Caller;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Purpose;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Scope;
import com.smartcattle.core_service.domain.support.SupportConversationRepository;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.SupportTicketRepository;
import com.smartcattle.core_service.domain.support.SupportTicketWorkflowRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SupportAttachmentAuthorizer {
    private final JdbcTemplate jdbc;
    private final SupportConversationRepository conversations;
    private final SupportTicketRepository tickets;
    private final SupportTicketWorkflowRepository workflow;

    UUID farm(Purpose purpose, UUID parent) {
        String table = switch (purpose) {
            case SUPPORT_CONVERSATION_MESSAGE -> "support_conversations";
            case SUPPORT_TICKET_MESSAGE -> "support_tickets";
            default -> throw new AppException(ErrorCode.FORBIDDEN);
        };
        return jdbc.query("SELECT farm_id FROM " + table + " WHERE id=?", (row, number) -> row.getObject(1, UUID.class), parent)
                .stream().findFirst().orElseThrow(this::notFound);
    }

    void authorize(Caller caller, Scope scope, boolean write) {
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
    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND); }
}
