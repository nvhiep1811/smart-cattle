package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.domain.attachment.api.AttachmentLinks;

import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageRow;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentModels.Manifest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Internal ticket binding orchestration; the public transaction boundary is AttachmentBindingService. */
@Component
@RequiredArgsConstructor
class TicketAttachmentBindings {
    private final AttachmentProperties properties;
    private final AttachmentAuthorizer authorizer;
    private final AttachmentRepository manifests;
    private final AttachmentMessageRegistry messages;

    List<FileSummary> bind(Caller caller,BindingTarget target,UUID draft,List<UUID> ids) {
        if(target.parentId()==null || target.resourceId()==null || ids==null || ids.isEmpty() || ids.size()>5
                || ids.stream().anyMatch(id->id==null) || new HashSet<>(ids).size()!=ids.size()) throw invalid();
        if(!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Attachments are disabled");
        if(draft!=null && caller.channel()!=AccessChannel.TENANT) throw new AppException(ErrorCode.FORBIDDEN);
        var scope=authorizer.lockSupportTicket(caller,target.parentId());
        if(!scope.farmId().equals(target.farmId())) throw notFound();
        messages.access(target.purpose()).authorizeBinding(caller,target,draft);
        List<UUID> existing=messages.links(target.purpose()).boundIds(caller,target,draft);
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
            messages.links(target.purpose()).insertDraftConsumption(caller,target,draft);
            if(manifests.consumeDraft(draft)!=1) throw conflict();
        }
        List<FileSummary> result=new ArrayList<>();
        for(int position=0;position<ids.size();position++) {
            Manifest file=locked.get(ids.get(position));
            manifests.recordBinding(file.id(), target.farmId(), origin);
            messages.links(target.purpose()).insertLink(caller,target,draft,origin,file.id(),position);
            if(manifests.bindReady(file.id(), target.farmId())!=1) throw conflict();
            result.add(new FileSummary(file.id(),file.fileName(),file.verifiedMediaType(),file.actualBytes(),State.BOUND,
                    AttachmentLinks.path(caller,file.id())+"/content"));
        }
        return List.copyOf(result);
    }

    Map<UUID,List<FileSummary>> files(Caller caller,List<UUID> resources) {
        if(resources==null || resources.size()>50 || resources.stream().anyMatch(id->id==null)
                || new HashSet<>(resources).size()!=resources.size()) throw invalid();
        authorizer.authorizeSupportRead(caller);
        if(resources.isEmpty()) return Map.of();
        Map<UUID,List<FileSummary>> result=new LinkedHashMap<>();
        for (AttachmentMessageRow row : messages.links(Purpose.SUPPORT_TICKET_MESSAGE)
                .messageRows(caller,Purpose.SUPPORT_TICKET_MESSAGE,resources)) {
            List<FileSummary> files=result.computeIfAbsent(row.resourceId(),id->new ArrayList<>());
            if(row.attachmentId()!=null) {
                if(!State.BOUND.name().equals(row.state())) throw conflict();
                files.add(new FileSummary(row.attachmentId(),row.fileName(),row.mediaType(),
                        row.bytes(),State.BOUND,AttachmentLinks.path(caller,row.attachmentId())+"/content"));
            }
        }
        if(result.size()!=resources.size()) throw notFound();
        result.replaceAll((id,files)->List.copyOf(files));
        return Map.copyOf(result);
    }
    private AppException invalid(){return new AppException(ErrorCode.INVALID_INPUT);}
    private AppException notFound(){return new AppException(ErrorCode.RESOURCE_NOT_FOUND);}
    private AppException conflict(){return new AppException(ErrorCode.CONFLICT,"Attachment is not ready or is already bound");}
}
