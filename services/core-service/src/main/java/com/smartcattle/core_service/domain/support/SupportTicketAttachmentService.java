package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.domain.attachment.AttachmentBindingService;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Caller;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Purpose;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Detail;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Detail contains only the actual opening's files, never those of the latest reply. */
@Service
@RequiredArgsConstructor
public class SupportTicketAttachmentService {
    private final JdbcTemplate jdbc;
    private final AttachmentBindingService bindings;

    @Transactional(propagation=Propagation.MANDATORY)
    public Detail detail(Detail ticket,Caller caller) {
        var opening=jdbc.query("SELECT id FROM support_ticket_messages WHERE ticket_id=? AND command_scope='OPENING' AND sequence=0",
                (row,n)->row.getObject(1,UUID.class),ticket.id());
        // Also revalidate live actor access on text-only details; the caller already scoped the parent.
        var files=bindings.listForResources(caller,Purpose.SUPPORT_TICKET_MESSAGE,opening);
        return ticket.withAttachments(opening.isEmpty()?List.of():files.get(opening.getFirst()));
    }
}
