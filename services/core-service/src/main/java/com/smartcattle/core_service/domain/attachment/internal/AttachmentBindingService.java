package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;

import com.smartcattle.core_service.domain.attachment.api.AttachmentLinks;

import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageRow;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentModels.Manifest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Joins the domain message transaction; never performs network/storage work. */
@Service
@RequiredArgsConstructor
public class AttachmentBindingService implements AttachmentBindings {
    private final AttachmentProperties properties;
    private final AttachmentAuthorizer authorizer;
    private final AttachmentRepository manifests;
    private final TicketAttachmentBindings ticketBindings;
    private final AttachmentPurposeRegistry purposes;
    private final AttachmentMessageRegistry messages;

    @Transactional(propagation = Propagation.MANDATORY)
    public List<FileSummary> bind(Caller caller, BindingTarget target, List<UUID> ids) {
        if(target!=null && purposes.handles(target.purpose())) return bindExtension(caller,target,ids);
        if (target != null && target.purpose() == Purpose.SUPPORT_TICKET_MESSAGE) return ticketBindings.bind(caller,target,null,ids);
        if (target != null && target.purpose() == Purpose.SUPPORT_CONVERSATION_MESSAGE) {
            return bindSupportConversation(caller, target, null, ids);
        }
        if (target == null || target.purpose() != Purpose.FARM_CHAT_MESSAGE || target.resourceId() == null
                || target.parentId() == null || ids == null || ids.isEmpty() || ids.size() > 5
                || ids.stream().anyMatch(id -> id == null) || new HashSet<>(ids).size() != ids.size()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Attachments are disabled");
        var scope = authorizer.authorizeIntent(caller, new IntentRequest(target.purpose(), target.parentId(), null, null, null, 0));
        if (!scope.farmId().equals(target.farmId())) throw notFound();
        messages.access(target.purpose()).authorizeBinding(caller,target,null);
        manifests.lockCapacity(target.farmId());
        Map<UUID, Manifest> files = new LinkedHashMap<>();
        for (UUID id : ids.stream().sorted(Comparator.naturalOrder()).toList()) {
            Manifest file = manifests.lockForBinding(target.farmId(), id).orElseThrow(this::notFound);
            if (!file.scope().uploaderId().equals(caller.userId()) || file.scope().purpose() != target.purpose()
                    || !target.parentId().equals(file.scope().parentId())) throw notFound();
            files.put(id, file);
        }
        // A direct retry of this port also remains idempotent, but no file can migrate to a new message.
        List<UUID> existing = messages.links(target.purpose()).boundIds(caller,target,null);
        if (!existing.isEmpty()) {
            if (!existing.equals(ids)) throw conflict();
            return listForResources(caller, target.purpose(), List.of(target.resourceId())).get(target.resourceId());
        }
        Instant afterLocks = Instant.now();
        long total = 0;
        for (Manifest file : files.values()) {
            if (file.state() != State.READY || !file.expiresAt().isAfter(afterLocks)
                    || file.actualBytes() == null || file.actualBytes() != file.expectedBytes()
                    || file.verifiedMediaType() == null || !file.verifiedMediaType().equals(file.declaredMediaType())) throw conflict();
            total += file.actualBytes();
        }
        if (total > 20L * 1024 * 1024) throw new AppException(ErrorCode.INVALID_INPUT, "Attachments exceed the message byte limit");
        List<FileSummary> result = new ArrayList<>();
        for (int position = 0; position < ids.size(); position++) {
            Manifest file = files.get(ids.get(position));
            manifests.recordBinding(file.id(), target.farmId(), target.purpose());
            messages.links(target.purpose()).insertLink(caller,target,null,target.purpose(),file.id(),position);
            int changed = manifests.bindReady(file.id(), target.farmId());
            if (changed != 1) throw conflict();
            // Keep physical storage capacity: only unbound count/byte queries exclude BOUND.
            result.add(new FileSummary(file.id(), file.fileName(), file.verifiedMediaType(), file.actualBytes(), State.BOUND,
                    AttachmentLinks.path(caller, file.id()) + "/content"));
        }
        return List.copyOf(result);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(Caller caller, BindingTarget target, List<UUID> ids) {
        if (target == null || !purposes.handles(target.purpose()) || target.parentId() == null || target.resourceId() == null
                || ids == null || ids.isEmpty() || ids.stream().anyMatch(id -> id == null)) throw new AppException(ErrorCode.INVALID_INPUT);
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        purposes.require(target.purpose()).authorizeBinding(caller, target);
        for (UUID id : ids.stream().sorted().toList()) {
            var file = manifests.lockForBinding(target.farmId(), id).orElseThrow(this::notFound);
            if (file.state() != State.BOUND || file.scope().purpose() != target.purpose()
                    || !target.parentId().equals(file.scope().parentId())) throw notFound();
            if (manifests.releaseBound(target.farmId(), id) != 1) throw conflict();
        }
    }

    private List<FileSummary> bindExtension(Caller caller,BindingTarget target,List<UUID> ids) {
        if(target.parentId()==null || target.resourceId()==null || ids==null || ids.isEmpty() || ids.size()>5
                || ids.stream().anyMatch(id->id==null) || new HashSet<>(ids).size()!=ids.size()) throw new AppException(ErrorCode.INVALID_INPUT);
        if(!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        var scope=authorizer.authorizeIntent(caller,new IntentRequest(target.purpose(),target.parentId(),null,null,null,0));
        if(!scope.farmId().equals(target.farmId())) throw notFound();
        var handler=purposes.require(target.purpose()); handler.authorizeBinding(caller,target);
        List<UUID> existing=handler.boundIds(target);
        if(!existing.isEmpty()) {
            if(!existing.equals(ids)) throw conflict();
            return ids.stream().map(id->{
                var file=manifests.find(id,false).orElseThrow(this::notFound);
                authorizer.authorizeBoundExtension(caller,file.scope(),id);
                return new FileSummary(id,file.fileName(),file.verifiedMediaType(),file.actualBytes(),State.BOUND,AttachmentLinks.path(caller,id)+"/content");
            }).toList();
        }
        manifests.lockCapacity(target.farmId());
        Map<UUID,Manifest> files=new LinkedHashMap<>();
        for(UUID id:ids.stream().sorted().toList()) {
            var file=manifests.lockForBinding(target.farmId(),id).orElseThrow(this::notFound);
            if(!file.scope().uploaderId().equals(caller.userId()) || file.scope().purpose()!=target.purpose()
                    || !target.parentId().equals(file.scope().parentId())) throw notFound();
            files.put(id,file);
        }
        Instant now=Instant.now(); long bytes=0;
        for(var file:files.values()) {
            if(file.state()!=State.READY || !file.expiresAt().isAfter(now) || file.actualBytes()==null
                    || file.actualBytes()!=file.expectedBytes() || !file.declaredMediaType().equals(file.verifiedMediaType())) throw conflict();
            boolean okType = "image/png".equals(file.verifiedMediaType()) || "image/jpeg".equals(file.verifiedMediaType())
                    || (target.purpose() == Purpose.LOT_DOCUMENT && "application/pdf".equals(file.verifiedMediaType()));
            if(!okType) throw new AppException(ErrorCode.INVALID_INPUT);
            bytes+=file.actualBytes();
        }
        long maxTotal = target.purpose() == Purpose.LOT_DOCUMENT ? 50L * 1024 * 1024 : 20L * 1024 * 1024;
        if(bytes>maxTotal) throw new AppException(ErrorCode.INVALID_INPUT);
        for(var file:files.values()) {
            manifests.recordBinding(file.id(), target.farmId(), target.purpose());
            if(manifests.bindReady(file.id(), target.farmId())!=1) throw conflict();
        }
        handler.link(caller,target,ids);
        return ids.stream().map(id->{var file=files.get(id);return new FileSummary(id,file.fileName(),file.verifiedMediaType(),file.actualBytes(),State.BOUND,AttachmentLinks.path(caller,id)+"/content");}).toList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, List<FileSummary>> listForResources(Caller caller, Purpose purpose, List<UUID> resourceIds) {
        if (purpose == Purpose.SUPPORT_TICKET_MESSAGE) return ticketBindings.files(caller,resourceIds);
        if (purpose == Purpose.SUPPORT_CONVERSATION_MESSAGE) return supportConversationFiles(caller, resourceIds);
        if (purpose != Purpose.FARM_CHAT_MESSAGE || resourceIds == null || resourceIds.size() > 50
                || resourceIds.stream().anyMatch(id -> id == null) || new HashSet<>(resourceIds).size() != resourceIds.size()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        authorizer.authorizeChatRead(caller);
        if (resourceIds.isEmpty()) return Map.of();
        Map<UUID, List<FileSummary>> result = new LinkedHashMap<>();
        for (AttachmentMessageRow row : messages.links(purpose).messageRows(caller,purpose,resourceIds)) {
            List<FileSummary> files = result.computeIfAbsent(row.resourceId(), ignored -> new ArrayList<>());
            if (row.attachmentId() != null) {
                if (!State.BOUND.name().equals(row.state())) throw conflict();
                files.add(new FileSummary(row.attachmentId(), row.fileName(), row.mediaType(),
                        row.bytes(), State.BOUND, AttachmentLinks.path(caller, row.attachmentId()) + "/content"));
            }
        }
        if (result.size() != resourceIds.size()) throw notFound();
        result.replaceAll((id, files) -> List.copyOf(files));
        return Map.copyOf(result);
    }

    /** Must be called only inside the successful create action, never before receipt replay. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<FileSummary> bindDraft(Caller caller, BindingTarget target, UUID draftId, List<UUID> ids) {
        if (draftId != null && target != null && target.purpose() == Purpose.LOT_DOCUMENT) {
            return bindLotDocumentDraft(caller, target, draftId, ids);
        }
        if(draftId!=null && target!=null && target.purpose()==Purpose.SUPPORT_TICKET_MESSAGE) return ticketBindings.bind(caller,target,draftId,ids);
        if (draftId == null || target == null || target.purpose() != Purpose.SUPPORT_CONVERSATION_MESSAGE) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return bindSupportConversation(caller, target, draftId, ids);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void consumeDraft(Caller caller, Purpose purpose, UUID draftId) {
        if (draftId == null || purpose != Purpose.LOT_DOCUMENT_CREATE) throw new AppException(ErrorCode.INVALID_INPUT);
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Attachments are disabled");
        authorizer.authorizeIntent(caller, new IntentRequest(purpose, null, draftId, null, null, 0));
        if (manifests.consumeDraft(draftId) != 1) throw conflict();
    }

    private List<FileSummary> bindLotDocumentDraft(Caller caller, BindingTarget target, UUID draftId, List<UUID> ids) {
        if (target.resourceId() == null || ids == null || ids.isEmpty() || ids.size() > 20
                || ids.stream().anyMatch(id -> id == null) || new HashSet<>(ids).size() != ids.size()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Attachments are disabled");
        if (caller.channel() != AccessChannel.TENANT) throw new AppException(ErrorCode.FORBIDDEN);
        var scope = authorizer.authorizeIntent(caller, new IntentRequest(Purpose.LOT_DOCUMENT_CREATE, null, draftId, null, null, 0));
        if (!scope.farmId().equals(target.farmId())) throw notFound();
        var handler = purposes.require(Purpose.LOT_DOCUMENT);
        handler.authorizeBinding(caller, target);
        manifests.lockCapacity(target.farmId());
        Map<UUID, Manifest> files = new LinkedHashMap<>();
        for (UUID id : ids.stream().sorted(Comparator.naturalOrder()).toList()) {
            Manifest file = manifests.lockForBinding(target.farmId(), id).orElseThrow(this::notFound);
            if (!file.scope().uploaderId().equals(caller.userId())
                    || file.scope().purpose() != Purpose.LOT_DOCUMENT_CREATE
                    || !draftId.equals(file.scope().draftId())) {
                throw notFound();
            }
            files.put(id, file);
        }
        Instant now = Instant.now();
        long bytes = 0;
        for (Manifest file : files.values()) {
            if (file.state() != State.READY || !file.expiresAt().isAfter(now)
                    || file.actualBytes() == null || file.actualBytes() != file.expectedBytes()
                    || file.verifiedMediaType() == null || !file.declaredMediaType().equals(file.verifiedMediaType())) {
                throw conflict();
            }
            boolean okType = "image/png".equals(file.verifiedMediaType())
                    || "image/jpeg".equals(file.verifiedMediaType())
                    || "application/pdf".equals(file.verifiedMediaType());
            if (!okType) throw new AppException(ErrorCode.INVALID_INPUT);
            bytes += file.actualBytes();
        }
        if (bytes > 50L * 1024 * 1024) throw new AppException(ErrorCode.INVALID_INPUT);
        for (Manifest file : files.values()) {
            manifests.recordBinding(file.id(), target.farmId(), Purpose.LOT_DOCUMENT_CREATE);
            if (manifests.bindReady(file.id(), target.farmId()) != 1) throw conflict();
        }
        handler.link(caller, target, ids);
        return ids.stream().map(id -> {
            Manifest file = files.get(id);
            return new FileSummary(id, file.fileName(), file.verifiedMediaType(), file.actualBytes(), State.BOUND,
                    AttachmentLinks.path(caller, id) + "/content");
        }).toList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockSupportTicket(Caller caller,UUID ticketId) { authorizer.lockSupportTicket(caller,ticketId); }

    private List<FileSummary> bindSupportConversation(Caller caller, BindingTarget target, UUID draftId, List<UUID> ids) {
        if (target.parentId() == null || target.resourceId() == null || ids == null || ids.isEmpty() || ids.size() > 5
                || ids.stream().anyMatch(id -> id == null) || new HashSet<>(ids).size() != ids.size()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Attachments are disabled");
        Purpose origin = draftId == null ? Purpose.SUPPORT_CONVERSATION_MESSAGE : Purpose.SUPPORT_CONVERSATION_CREATE;
        if (draftId != null && caller.channel() != AccessChannel.TENANT) throw new AppException(ErrorCode.FORBIDDEN);
        // Authorize and lock the actual parent before replay, without requiring an unused draft.
        var scope = authorizer.authorizeIntent(caller, new IntentRequest(Purpose.SUPPORT_CONVERSATION_MESSAGE,
                target.parentId(), null, null, null, 0));
        if (!scope.farmId().equals(target.farmId())) throw notFound();
        messages.access(target.purpose()).authorizeBinding(caller,target,draftId);
        List<UUID> existing = messages.links(target.purpose()).boundIds(caller,target,draftId);
        if (!existing.isEmpty()) {
            if (!existing.equals(ids)) throw conflict();
            return supportConversationFiles(caller, List.of(target.resourceId())).get(target.resourceId());
        }
        if (draftId != null) {
            authorizer.authorizeIntent(caller, new IntentRequest(origin, null, draftId, null, null, 0));
        }
        manifests.lockCapacity(target.farmId());
        Map<UUID, Manifest> files = new LinkedHashMap<>();
        for (UUID id : ids.stream().sorted().toList()) {
            Manifest file = manifests.lockForBinding(target.farmId(), id).orElseThrow(this::notFound);
            if (!file.scope().uploaderId().equals(caller.userId()) || file.scope().purpose() != origin
                    || (draftId == null ? !target.parentId().equals(file.scope().parentId()) : !draftId.equals(file.scope().draftId()))) throw notFound();
            files.put(id, file);
        }
        Instant afterLocks = Instant.now();
        long total = 0;
        for (Manifest file : files.values()) {
            if (file.state() != State.READY || !file.expiresAt().isAfter(afterLocks) || file.actualBytes() == null
                    || file.actualBytes() != file.expectedBytes() || file.verifiedMediaType() == null
                    || !file.verifiedMediaType().equals(file.declaredMediaType())) throw conflict();
            total += file.actualBytes();
        }
        if (total > 20L * 1024 * 1024) throw new AppException(ErrorCode.INVALID_INPUT, "Attachments exceed the message byte limit");
        if (draftId != null) {
            messages.links(target.purpose()).insertDraftConsumption(caller,target,draftId);
            int consumed = manifests.consumeDraft(draftId);
            if (consumed != 1) throw conflict();
        }
        List<FileSummary> result = new ArrayList<>();
        for (int position = 0; position < ids.size(); position++) {
            Manifest file = files.get(ids.get(position));
            manifests.recordBinding(file.id(), target.farmId(), origin);
            messages.links(target.purpose()).insertLink(caller,target,draftId,origin,file.id(),position);
            int bound = manifests.bindReady(file.id(), target.farmId());
            if (bound != 1) throw conflict();
            result.add(new FileSummary(file.id(), file.fileName(), file.verifiedMediaType(), file.actualBytes(), State.BOUND,
                    AttachmentLinks.path(caller, file.id()) + "/content"));
        }
        return List.copyOf(result);
    }

    private Map<UUID, List<FileSummary>> supportConversationFiles(Caller caller, List<UUID> resourceIds) {
        if (resourceIds == null || resourceIds.size() > 50 || resourceIds.stream().anyMatch(id -> id == null)
                || new HashSet<>(resourceIds).size() != resourceIds.size()) throw new AppException(ErrorCode.INVALID_INPUT);
        authorizer.authorizeSupportRead(caller);
        if (resourceIds.isEmpty()) return Map.of();
        Map<UUID, List<FileSummary>> result = new LinkedHashMap<>();
        for (AttachmentMessageRow row : messages.links(Purpose.SUPPORT_CONVERSATION_MESSAGE)
                .messageRows(caller,Purpose.SUPPORT_CONVERSATION_MESSAGE,resourceIds)) {
            List<FileSummary> files = result.computeIfAbsent(row.resourceId(), ignored -> new ArrayList<>());
            if (row.attachmentId() != null) {
                if (!State.BOUND.name().equals(row.state())) throw conflict();
                files.add(new FileSummary(row.attachmentId(), row.fileName(), row.mediaType(),
                        row.bytes(), State.BOUND, AttachmentLinks.path(caller, row.attachmentId()) + "/content"));
            }
        }
        if (result.size() != resourceIds.size()) throw notFound();
        result.replaceAll((id, files) -> List.copyOf(files));
        return Map.copyOf(result);
    }
    private AppException conflict() { return new AppException(ErrorCode.CONFLICT, "Attachment is not ready or is already bound"); }
    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND); }
}
