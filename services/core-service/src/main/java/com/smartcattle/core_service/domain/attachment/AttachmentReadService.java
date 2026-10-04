package com.smartcattle.core_service.domain.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.AttachmentDtos.Metadata;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Caller;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Manifest;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Purpose;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.State;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Short DB read transaction only. BOUND authorization delegates to existing real-message ACL. */
@Service
@RequiredArgsConstructor
public class AttachmentReadService {
    private final AttachmentProperties properties;
    private final AttachmentRepository manifests;
    private final AttachmentIntentService intents;
    private final AttachmentBindingService bindings;
    private final JdbcTemplate jdbc;
    private final AttachmentPurposeRegistry purposes;
    private final AttachmentAuthorizer authorizer;
    record Content(UUID farm,UUID attachment,UUID attempt,String fileName,String mediaType,long bytes) {}
    @Transactional
    public Metadata describe(Caller caller,UUID id) {
        requireEnabled();
        Manifest file=find(id);
        if(file.state()!=State.BOUND) return AttachmentHttpSupport.paths(caller,intents.get(caller,id));
        authorizeBound(caller,file);
        return AttachmentHttpSupport.paths(caller,new Metadata(id,State.BOUND,file.fileName(),file.verifiedMediaType(),file.actualBytes(),
                file.expiresAt(),null,null,null));
    }
    @Transactional
    public Content content(Caller caller,UUID id) {
        requireEnabled(); Manifest file=find(id);
        if(file.state()!=State.BOUND) {
            intents.get(caller,id); // Live ownership first; never expose a foreign state.
            throw new AppException(ErrorCode.CONFLICT,"Attachment is not bound to a readable message");
        }
        authorizeBound(caller,file);
        // BOUND requires independently verified immutable content. A lost ACK does not prohibit
        // reading it; writer closure remains mandatory for cleanup and releasing capacity.
        List<UUID> attempts=jdbc.query("SELECT id FROM attachment_upload_attempts WHERE attachment_id=? AND farm_id=? AND status='STORED'",
                (row,index)->row.getObject(1,UUID.class),id,file.scope().farmId());
        if(attempts.size()!=1 || file.actualBytes()==null || file.actualBytes()<1 || file.actualBytes()>10485760 || file.verifiedMediaType()==null) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        return new Content(file.scope().farmId(),id,attempts.getFirst(),file.fileName(),file.verifiedMediaType(),file.actualBytes());
    }
    private void authorizeBound(Caller caller,Manifest file) {
        if(purposes.handles(file.scope().purpose())) {
            authorizer.authorizeBoundExtension(caller,file.scope(),file.id()); return;
        }
        Purpose purpose=switch(file.scope().purpose()) {
            case FARM_CHAT_MESSAGE -> Purpose.FARM_CHAT_MESSAGE;
            case SUPPORT_CONVERSATION_MESSAGE,SUPPORT_CONVERSATION_CREATE -> Purpose.SUPPORT_CONVERSATION_MESSAGE;
            case SUPPORT_TICKET_MESSAGE,SUPPORT_TICKET_CREATE -> Purpose.SUPPORT_TICKET_MESSAGE;
            default -> throw new AppException(ErrorCode.FORBIDDEN);
        };
        String table=switch(purpose) {
            case FARM_CHAT_MESSAGE -> "farm_chat_attachment_links";
            case SUPPORT_CONVERSATION_MESSAGE -> "support_conversation_attachment_links";
            case SUPPORT_TICKET_MESSAGE -> "support_ticket_attachment_links";
            default -> throw new AppException(ErrorCode.FORBIDDEN);
        };
        var resources=jdbc.query("SELECT message_id FROM "+table+" WHERE attachment_id=? AND farm_id=?",
                (row,index)->row.getObject(1,UUID.class),file.id(),file.scope().farmId());
        if(resources.size()!=1) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
        var files=bindings.listForResources(caller,purpose,resources).get(resources.getFirst());
        if(files==null || files.stream().noneMatch(summary->summary.id().equals(file.id()))) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
    }
    private Manifest find(UUID id) {
        if(id==null) throw new AppException(ErrorCode.INVALID_INPUT);
        return manifests.find(id,false).orElseThrow(()->new AppException(ErrorCode.RESOURCE_NOT_FOUND));
    }
    private void requireEnabled() { if(!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
}
