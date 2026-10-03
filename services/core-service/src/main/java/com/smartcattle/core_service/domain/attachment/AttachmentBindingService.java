package com.smartcattle.core_service.domain.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.BindingTarget;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.AccessChannel;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Caller;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Manifest;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Purpose;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.State;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Joins the domain message transaction; never performs network/storage work. */
@Service
@RequiredArgsConstructor
public class AttachmentBindingService {
    private final AttachmentProperties properties;
    private final AttachmentAuthorizer authorizer;
    private final AttachmentRepository manifests;
    private final JdbcTemplate jdbc;
    private final TicketAttachmentBindings ticketBindings;
    private final AttachmentPurposeRegistry purposes;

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
        boolean ownMessage = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_chat_messages m JOIN farm_memberships s ON s.id=m.sender_membership_id
                    WHERE m.id=? AND m.conversation_id=? AND s.farm_id=? AND s.user_id=?)
                """, Boolean.class, target.resourceId(), target.parentId(), target.farmId(), caller.userId()));
        if (!ownMessage) throw notFound();
        manifests.lockCapacity(target.farmId());
        Map<UUID, Manifest> files = new LinkedHashMap<>();
        for (UUID id : ids.stream().sorted(Comparator.naturalOrder()).toList()) {
            Manifest file = manifests.lockForBinding(target.farmId(), id).orElseThrow(this::notFound);
            if (!file.scope().uploaderId().equals(caller.userId()) || file.scope().purpose() != target.purpose()
                    || !target.parentId().equals(file.scope().parentId())) throw notFound();
            files.put(id, file);
        }
        // A direct retry of this port also remains idempotent, but no file can migrate to a new message.
        List<UUID> existing = jdbc.query("SELECT attachment_id FROM farm_chat_attachment_links WHERE farm_id=? AND message_id=? ORDER BY position",
                (row, number) -> row.getObject(1, UUID.class), target.farmId(), target.resourceId());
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
            jdbc.update("INSERT INTO attachment_bindings(attachment_id,farm_id,purpose) VALUES (?,?,?)",
                    file.id(), target.farmId(), target.purpose().name());
            jdbc.update("""
                    INSERT INTO farm_chat_attachment_links(attachment_id,farm_id,purpose,conversation_id,message_id,position)
                    VALUES (?,?,?,?,?,?)
                    """, file.id(), target.farmId(), target.purpose().name(), target.parentId(), target.resourceId(), position);
            int changed = jdbc.update("""
                    UPDATE attachments SET state='BOUND',version=version+1,io_token=NULL,io_lease_until=NULL,updated_at=clock_timestamp()
                        WHERE id=? AND farm_id=? AND state='READY' AND expires_at>clock_timestamp()
                    """, file.id(), target.farmId());
            if (changed != 1) throw conflict();
            // Keep physical storage capacity: only unbound count/byte queries exclude BOUND.
            result.add(new FileSummary(file.id(), file.fileName(), file.verifiedMediaType(), file.actualBytes(), State.BOUND,
                    AttachmentHttpSupport.path(caller, file.id()) + "/content"));
        }
        return List.copyOf(result);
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
                return new FileSummary(id,file.fileName(),file.verifiedMediaType(),file.actualBytes(),State.BOUND,AttachmentHttpSupport.path(caller,id)+"/content");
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
            if(!"image/png".equals(file.verifiedMediaType()) && !"image/jpeg".equals(file.verifiedMediaType())) throw new AppException(ErrorCode.INVALID_INPUT);
            bytes+=file.actualBytes();
        }
        if(bytes>20L*1024*1024) throw new AppException(ErrorCode.INVALID_INPUT);
        for(var file:files.values()) {
            jdbc.update("INSERT INTO attachment_bindings(attachment_id,farm_id,purpose) VALUES (?,?,?)",file.id(),target.farmId(),target.purpose().name());
            if(jdbc.update("UPDATE attachments SET state='BOUND',version=version+1,io_token=NULL,io_lease_until=NULL,updated_at=clock_timestamp() WHERE id=? AND farm_id=? AND state='READY' AND expires_at>clock_timestamp()",
                    file.id(),target.farmId())!=1) throw conflict();
        }
        handler.link(caller,target,ids);
        return ids.stream().map(id->{var file=files.get(id);return new FileSummary(id,file.fileName(),file.verifiedMediaType(),file.actualBytes(),State.BOUND,AttachmentHttpSupport.path(caller,id)+"/content");}).toList();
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
        String placeholders = resourceIds.stream().map(ignored -> "?").collect(Collectors.joining(","));
        List<Object> parameters = new ArrayList<>(resourceIds);
        parameters.add(caller.farmId()); parameters.add(caller.userId());
        Map<UUID, List<FileSummary>> result = new LinkedHashMap<>();
        // One query for the entire page, including live authorization of messages without attachments.
        jdbc.query("""
                SELECT m.id AS resource_id,a.id AS attachment_id,a.file_name,a.verified_media_type,a.actual_bytes,a.state
                FROM farm_chat_messages m JOIN farm_chat_conversations c ON c.id=m.conversation_id
                JOIN farms f ON f.id=c.farm_id AND f.status='ACTIVE'
                JOIN farm_chat_members p ON p.conversation_id=c.id
                JOIN farm_memberships u ON u.id=p.membership_id AND u.status='ACTIVE' AND u.farm_id=c.farm_id
                JOIN users actor ON actor.id=u.user_id AND actor.enabled=true AND actor.email_verified=true AND actor.platform_role IS NULL
                LEFT JOIN farm_chat_attachment_links l ON l.message_id=m.id AND l.farm_id=c.farm_id
                LEFT JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id
                WHERE m.id IN (%s) AND c.farm_id=? AND u.user_id=? AND c.status='ACTIVE'
                ORDER BY m.id,l.position
                """.formatted(placeholders), row -> {
                    UUID resource = row.getObject("resource_id", UUID.class);
                    List<FileSummary> files = result.computeIfAbsent(resource, ignored -> new ArrayList<>());
                    UUID file = row.getObject("attachment_id", UUID.class);
                    if (file != null) {
                        if (!State.BOUND.name().equals(row.getString("state"))) throw conflict();
                        files.add(new FileSummary(file, row.getString("file_name"), row.getString("verified_media_type"),
                                row.getLong("actual_bytes"), State.BOUND, AttachmentHttpSupport.path(caller, file) + "/content"));
                    }
                }, parameters.toArray());
        if (result.size() != resourceIds.size()) throw notFound();
        result.replaceAll((id, files) -> List.copyOf(files));
        return Map.copyOf(result);
    }

    /** Must be called only inside the successful create action, never before receipt replay. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<FileSummary> bindDraft(Caller caller, BindingTarget target, UUID draftId, List<UUID> ids) {
        if(draftId!=null && target!=null && target.purpose()==Purpose.SUPPORT_TICKET_MESSAGE) return ticketBindings.bind(caller,target,draftId,ids);
        if (draftId == null || target == null || target.purpose() != Purpose.SUPPORT_CONVERSATION_MESSAGE) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return bindSupportConversation(caller, target, draftId, ids);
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
        boolean owned = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM support_messages m JOIN support_conversations c ON c.id=m.conversation_id
                    WHERE m.id=? AND c.id=? AND c.farm_id=? AND m.sender_user_id=? AND m.command_scope=?
                        AND (?=false OR c.opened_by=m.sender_user_id))
                """, Boolean.class, target.resourceId(), target.parentId(), target.farmId(), caller.userId(),
                draftId == null ? "MESSAGE" : "CREATE", draftId != null));
        if (!owned) throw notFound();
        List<UUID> existing = jdbc.query("""
                SELECT attachment_id FROM support_conversation_attachment_links
                WHERE farm_id=? AND message_id=? AND draft_id IS NOT DISTINCT FROM ? ORDER BY position
                """, (row, number) -> row.getObject(1, UUID.class), target.farmId(), target.resourceId(), draftId);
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
            jdbc.update("""
                    INSERT INTO support_conversation_draft_consumptions(draft_id,farm_id,uploader_id,purpose,conversation_id)
                    VALUES (?,?,?,'SUPPORT_CONVERSATION_CREATE',?)
                    """, draftId, target.farmId(), caller.userId(), target.parentId());
            int consumed = jdbc.update("""
                    UPDATE attachment_drafts SET consumed_at=clock_timestamp()
                    WHERE id=? AND consumed_at IS NULL AND expires_at>clock_timestamp()
                    """, draftId);
            if (consumed != 1) throw conflict();
        }
        List<FileSummary> result = new ArrayList<>();
        for (int position = 0; position < ids.size(); position++) {
            Manifest file = files.get(ids.get(position));
            jdbc.update("INSERT INTO attachment_bindings(attachment_id,farm_id,purpose) VALUES (?,?,?)", file.id(), target.farmId(), origin.name());
            jdbc.update("""
                    INSERT INTO support_conversation_attachment_links(attachment_id,farm_id,uploader_id,purpose,
                        conversation_id,message_id,message_scope,source_conversation_id,draft_id,position)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                    """, file.id(), target.farmId(), caller.userId(), origin.name(), target.parentId(), target.resourceId(),
                    draftId == null ? "MESSAGE" : "CREATE", draftId == null ? target.parentId() : null, draftId, position);
            int bound = jdbc.update("""
                    UPDATE attachments SET state='BOUND',version=version+1,io_token=NULL,io_lease_until=NULL,updated_at=clock_timestamp()
                    WHERE id=? AND farm_id=? AND state='READY' AND expires_at>clock_timestamp()
                    """, file.id(), target.farmId());
            if (bound != 1) throw conflict();
            result.add(new FileSummary(file.id(), file.fileName(), file.verifiedMediaType(), file.actualBytes(), State.BOUND,
                    AttachmentHttpSupport.path(caller, file.id()) + "/content"));
        }
        return List.copyOf(result);
    }

    private Map<UUID, List<FileSummary>> supportConversationFiles(Caller caller, List<UUID> resourceIds) {
        if (resourceIds == null || resourceIds.size() > 50 || resourceIds.stream().anyMatch(id -> id == null)
                || new HashSet<>(resourceIds).size() != resourceIds.size()) throw new AppException(ErrorCode.INVALID_INPUT);
        authorizer.authorizeSupportRead(caller);
        if (resourceIds.isEmpty()) return Map.of();
        boolean admin = caller.channel() == AccessChannel.ADMIN;
        String acl = admin ? "" : """
                AND c.farm_id=? AND c.opened_by=? AND EXISTS(SELECT 1 FROM farm_memberships u JOIN farms f ON f.id=u.farm_id
                    WHERE u.farm_id=c.farm_id AND u.user_id=c.opened_by AND u.status='ACTIVE' AND f.status='ACTIVE')
                """;
        String placeholders = resourceIds.stream().map(ignored -> "?").collect(Collectors.joining(","));
        List<Object> parameters = new ArrayList<>(resourceIds);
        if (!admin) { parameters.add(caller.farmId()); parameters.add(caller.userId()); }
        Map<UUID, List<FileSummary>> result = new LinkedHashMap<>();
        jdbc.query("""
                SELECT m.id AS resource_id,a.id AS attachment_id,a.file_name,a.verified_media_type,a.actual_bytes,a.state
                FROM support_messages m JOIN support_conversations c ON c.id=m.conversation_id
                LEFT JOIN support_conversation_attachment_links l ON l.message_id=m.id AND l.farm_id=c.farm_id
                LEFT JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id
                WHERE m.id IN (%s) %s ORDER BY m.id,l.position
                """.formatted(placeholders, acl), row -> {
                    List<FileSummary> files = result.computeIfAbsent(row.getObject("resource_id", UUID.class), ignored -> new ArrayList<>());
                    UUID file = row.getObject("attachment_id", UUID.class);
                    if (file != null) {
                        if (!State.BOUND.name().equals(row.getString("state"))) throw conflict();
                        files.add(new FileSummary(file, row.getString("file_name"), row.getString("verified_media_type"),
                                row.getLong("actual_bytes"), State.BOUND, AttachmentHttpSupport.path(caller, file) + "/content"));
                    }
                }, parameters.toArray());
        if (result.size() != resourceIds.size()) throw notFound();
        result.replaceAll((id, files) -> List.copyOf(files));
        return Map.copyOf(result);
    }
    private AppException conflict() { return new AppException(ErrorCode.CONFLICT, "Attachment is not ready or is already bound"); }
    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND); }
}
