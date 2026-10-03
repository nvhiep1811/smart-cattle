package com.smartcattle.core_service.domain.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.AccessChannel;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.BindingTarget;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Caller;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Manifest;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Purpose;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.State;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Internal ticket-specific SQL; public transaction boundary is AttachmentBindingService. */
@Component
@RequiredArgsConstructor
class TicketAttachmentBindings {
    private final AttachmentProperties properties;
    private final AttachmentAuthorizer authorizer;
    private final AttachmentRepository manifests;
    private final JdbcTemplate jdbc;

    List<FileSummary> bind(Caller caller,BindingTarget target,UUID draft,List<UUID> ids) {
        if(target.parentId()==null || target.resourceId()==null || ids==null || ids.isEmpty() || ids.size()>5
                || ids.stream().anyMatch(id->id==null) || new HashSet<>(ids).size()!=ids.size()) throw invalid();
        if(!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Attachments are disabled");
        if(draft!=null && caller.channel()!=AccessChannel.TENANT) throw new AppException(ErrorCode.FORBIDDEN);
        var scope=authorizer.lockSupportTicket(caller,target.parentId());
        if(!scope.farmId().equals(target.farmId())) throw notFound();
        String messageScope=draft==null?"MESSAGE":"OPENING";
        boolean owned=Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM support_ticket_messages m JOIN support_tickets t ON t.id=m.ticket_id
                    WHERE m.id=? AND t.id=? AND t.farm_id=? AND m.sender_user_id=? AND m.command_scope=?
                        AND (?=false OR t.created_by=m.sender_user_id))
                """,Boolean.class,target.resourceId(),target.parentId(),target.farmId(),caller.userId(),messageScope,draft!=null));
        if(!owned) throw notFound();
        List<UUID> existing=jdbc.query("""
                SELECT attachment_id FROM support_ticket_attachment_links
                WHERE farm_id=? AND message_id=? AND draft_id IS NOT DISTINCT FROM ? ORDER BY position
                """,(row,n)->row.getObject(1,UUID.class),target.farmId(),target.resourceId(),draft);
        if(!existing.isEmpty()) {
            if(!existing.equals(ids)) throw conflict();
            return files(caller,List.of(target.resourceId())).get(target.resourceId());
        }
        // New bindings still obey CLOSED/RESOLVED rules; retries above only read their immutable result.
        authorizer.authorizeIntent(caller,new IntentRequest(Purpose.SUPPORT_TICKET_MESSAGE,target.parentId(),null,null,null,0));
        Purpose origin=draft==null?Purpose.SUPPORT_TICKET_MESSAGE:Purpose.SUPPORT_TICKET_CREATE;
        if(draft!=null) authorizer.authorizeIntent(caller,new IntentRequest(origin,null,draft,null,null,0));
        manifests.lockCapacity(target.farmId());
        Map<UUID,Manifest> locked=new LinkedHashMap<>();
        for(UUID id:ids.stream().sorted().toList()) {
            Manifest file=manifests.lockForBinding(target.farmId(),id).orElseThrow(this::notFound);
            if(!file.scope().uploaderId().equals(caller.userId()) || file.scope().purpose()!=origin
                    || (draft==null?!target.parentId().equals(file.scope().parentId()):!draft.equals(file.scope().draftId()))) throw notFound();
            locked.put(id,file);
        }
        Instant afterLocks=Instant.now(); long bytes=0;
        for(Manifest file:locked.values()) {
            if(file.state()!=State.READY || !file.expiresAt().isAfter(afterLocks) || file.actualBytes()==null
                    || file.actualBytes()!=file.expectedBytes() || file.verifiedMediaType()==null
                    || !file.verifiedMediaType().equals(file.declaredMediaType())) throw conflict();
            bytes+=file.actualBytes();
        }
        if(bytes>20L*1024*1024) throw invalid();
        if(draft!=null) {
            jdbc.update("""
                    INSERT INTO support_ticket_draft_consumptions(draft_id,farm_id,uploader_id,purpose,ticket_id)
                    VALUES (?,?,?,'SUPPORT_TICKET_CREATE',?)
                    """,draft,target.farmId(),caller.userId(),target.parentId());
            if(jdbc.update("UPDATE attachment_drafts SET consumed_at=clock_timestamp() WHERE id=? AND consumed_at IS NULL AND expires_at>clock_timestamp()",draft)!=1) throw conflict();
        }
        List<FileSummary> result=new ArrayList<>();
        for(int position=0;position<ids.size();position++) {
            Manifest file=locked.get(ids.get(position));
            jdbc.update("INSERT INTO attachment_bindings(attachment_id,farm_id,purpose) VALUES (?,?,?)",file.id(),target.farmId(),origin.name());
            jdbc.update("""
                    INSERT INTO support_ticket_attachment_links(attachment_id,farm_id,uploader_id,purpose,ticket_id,
                        message_id,message_scope,source_ticket_id,draft_id,position) VALUES (?,?,?,?,?,?,?,?,?,?)
                    """,file.id(),target.farmId(),caller.userId(),origin.name(),target.parentId(),target.resourceId(),messageScope,
                    draft==null?target.parentId():null,draft,position);
            if(jdbc.update("""
                    UPDATE attachments SET state='BOUND',version=version+1,io_token=NULL,io_lease_until=NULL,updated_at=clock_timestamp()
                    WHERE id=? AND farm_id=? AND state='READY' AND expires_at>clock_timestamp()
                    """,file.id(),target.farmId())!=1) throw conflict();
            result.add(new FileSummary(file.id(),file.fileName(),file.verifiedMediaType(),file.actualBytes(),State.BOUND,
                    AttachmentHttpSupport.path(caller,file.id())+"/content"));
        }
        return List.copyOf(result);
    }

    Map<UUID,List<FileSummary>> files(Caller caller,List<UUID> resources) {
        if(resources==null || resources.size()>50 || resources.stream().anyMatch(id->id==null)
                || new HashSet<>(resources).size()!=resources.size()) throw invalid();
        authorizer.authorizeSupportRead(caller);
        if(resources.isEmpty()) return Map.of();
        boolean admin=caller.channel()==AccessChannel.ADMIN;
        String acl=admin?"":"""
                AND t.farm_id=? AND t.created_by=? AND EXISTS(SELECT 1 FROM farm_memberships u JOIN farms f ON f.id=u.farm_id
                    WHERE u.farm_id=t.farm_id AND u.user_id=t.created_by AND u.status='ACTIVE' AND f.status='ACTIVE')
                """;
        String placeholders=resources.stream().map(id->"?").collect(Collectors.joining(","));
        List<Object> parameters=new ArrayList<>(resources);
        if(!admin){parameters.add(caller.farmId());parameters.add(caller.userId());}
        Map<UUID,List<FileSummary>> result=new LinkedHashMap<>();
        jdbc.query("""
                SELECT m.id AS resource_id,a.id AS attachment_id,a.file_name,a.verified_media_type,a.actual_bytes,a.state
                FROM support_ticket_messages m JOIN support_tickets t ON t.id=m.ticket_id
                LEFT JOIN support_ticket_attachment_links l ON l.message_id=m.id AND l.farm_id=t.farm_id
                LEFT JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id
                WHERE m.id IN (%s) %s ORDER BY m.id,l.position
                """.formatted(placeholders,acl),row->{
                    List<FileSummary> files=result.computeIfAbsent(row.getObject("resource_id",UUID.class),id->new ArrayList<>());
                    UUID file=row.getObject("attachment_id",UUID.class);
                    if(file!=null) {
                        if(!State.BOUND.name().equals(row.getString("state"))) throw conflict();
                        files.add(new FileSummary(file,row.getString("file_name"),row.getString("verified_media_type"),
                                row.getLong("actual_bytes"),State.BOUND,AttachmentHttpSupport.path(caller,file)+"/content"));
                    }
                },parameters.toArray());
        if(result.size()!=resources.size()) throw notFound();
        result.replaceAll((id,files)->List.copyOf(files));
        return Map.copyOf(result);
    }
    private AppException invalid(){return new AppException(ErrorCode.INVALID_INPUT);}
    private AppException notFound(){return new AppException(ErrorCode.RESOURCE_NOT_FOUND);}
    private AppException conflict(){return new AppException(ErrorCode.CONFLICT,"Attachment is not ready or is already bound");}
}
