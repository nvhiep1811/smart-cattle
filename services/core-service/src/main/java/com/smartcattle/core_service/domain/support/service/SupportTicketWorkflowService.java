package com.smartcattle.core_service.domain.support.service;

import com.smartcattle.core_service.domain.support.spi.SupportNotices;
import com.smartcattle.core_service.domain.support.SupportTicketPolicy;
import com.smartcattle.core_service.domain.support.exception.SupportTicketNotFoundException;
import com.smartcattle.core_service.domain.support.repository.SupportTicketRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketWorkflowRepository;
import com.smartcattle.core_service.domain.support.repository.SupportAdminRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Assign;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Accept;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.ChangeStatus;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Classification;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Message;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Reply;
import com.smartcattle.core_service.domain.support.dto.SupportTicketWorkflowDtos.Reopen;
import com.smartcattle.core_service.domain.support.repository.SupportTicketWorkflowRepository.State;
import com.smartcattle.core_service.domain.support.service.SupportTicketNotificationPublisher.Event;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.CloseReason;
import jakarta.validation.Validator;
import java.util.UUID;
import java.util.List;
import java.util.HashSet;
import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SupportTicketWorkflowService {
    private final FarmCommandGuard guard;
    private final SupportTicketRepository tickets;
    private final SupportTicketWorkflowRepository workflow;
    private final SupportAdminRepository admins;
    private final SupportTicketNotificationPublisher notifications;
    private final Validator validator;
    private final SupportTicketPolicy policy;
    private final AttachmentBindings bindings;
    private final SupportTicketAttachmentService attachmentDetails;
    private final SupportNotices platformNotices;

    @Transactional
    public Message replyMember(UUID farm, UUID id, String key, Reply request) {
        UUID actor = guard.lock(farm, false);
        return reply(workflow.lockMine(id, farm, actor), actor, key, request, false);
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public Message replyAdmin(UUID id, String key, Reply request) {
        UUID actor = adminActor();
        if(request!=null && !request.attachmentIds().isEmpty()) bindings.lockSupportTicket(new Caller(actor,null,AccessChannel.ADMIN),id);
        State before = workflow.lockAdmin(id);
        if (!admins.lockActive(actor)) throw new AppException(ErrorCode.FORBIDDEN);
        return reply(before, actor, key, request, true);
    }

    @Transactional
    public Detail acceptMember(UUID farm, UUID id, Accept request) {
        UUID actor = guard.lock(farm, false);
        validate(request);
        String comment = request.comment() == null || request.comment().isBlank() ? null : request.comment().strip();
        if (comment != null && (request.rating() == null || comment.indexOf('\0') >= 0)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "A comment needs a rating from 1 to 5");
        }
        State before = workflow.lockMine(id, farm, actor);
        requireVersion(before, request.expectedVersion());
        requireResolved(before);
        workflow.updateAndAudit(before, actor, "CHANGE_STATUS", Status.CLOSED, before.assignee(),
                CloseReason.MEMBER_ACCEPTED, request.rating(), comment);
        platformNotices.ticketAccepted(before.id(), before.farmId(), request.rating());
        return attachmentDetails.detail(tickets.findMine(farm, actor, id).orElseThrow(SupportTicketNotFoundException::new),new Caller(actor,farm,AccessChannel.TENANT));
    }

    /** One batch of the auto-close job; the scheduler repeats until a batch comes back short. */
    @Transactional
    public int autoCloseBatch(int limit) {
        var closed = workflow.autoCloseDue(policy.autoCloseAfter(), limit);
        for (UUID ticket : closed) notifications.changed(ticket, null, Event.AUTO_CLOSED);
        return closed.size();
    }

    @Transactional
    public Detail reopenMember(UUID farm, UUID id, Reopen request) {
        UUID actor = guard.lock(farm, false);
        validate(request);
        State before = workflow.lockMine(id, farm, actor);
        requireVersion(before, request.expectedVersion());
        requireResolved(before);
        String reason = request.reason().strip();
        if (reason.indexOf('\0') >= 0) throw new AppException(ErrorCode.INVALID_INPUT);
        workflow.insertMessage(before, actor, SupportTicketWorkflowRepository.REOPEN_KEY_PREFIX + UUID.randomUUID(), reason);
        workflow.updateAndAudit(before, actor, "CHANGE_STATUS", Status.IN_PROGRESS, before.assignee());
        platformNotices.ticketReopened(before.id(), before.farmId(), reason);
        return attachmentDetails.detail(tickets.findMine(farm, actor, id).orElseThrow(SupportTicketNotFoundException::new),new Caller(actor,farm,AccessChannel.TENANT));
    }

    private Message reply(State before, UUID actor, String key, Reply request, boolean adminReply) {
        validate(request);
        String content=request.content()==null?"":request.content().strip();
        List<UUID> ids=request.attachmentIds();
        if (key == null || key.isBlank() || key.length()>128 || key.indexOf('\0')>=0 || content.indexOf('\0')>=0
                || (content.isEmpty() && ids.isEmpty()) || new HashSet<>(ids).size()!=ids.size()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        // The reopen prefix marks a "Chưa ổn" reason; a reply using it would pass as one.
        if (key.startsWith(SupportTicketWorkflowRepository.REOPEN_KEY_PREFIX)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Idempotency-Key uses a reserved prefix");
        }
        Caller caller=new Caller(actor,before.farmId(),adminReply?AccessChannel.ADMIN:AccessChannel.TENANT);
        var replay = workflow.replay(before.id(), actor, key);
        if (replay.isPresent()) {
            Message stored=replay.get().withAttachments(bindings.listForResources(caller,Purpose.SUPPORT_TICKET_MESSAGE,List.of(replay.get().id())).get(replay.get().id()));
            if (!stored.content().equals(content) || !stored.attachments().stream().map(file->file.id()).toList().equals(ids))
                throw new AppException(ErrorCode.CONFLICT, "Idempotency key was used with different content or attachments");
            return stored;
        }
        requireOpen(before);
        if (!adminReply && before.status() == Status.RESOLVED) {
            throw new AppException(ErrorCode.CONFLICT, "Resolve or reopen the ticket before replying");
        }
        Message message = workflow.insertMessage(before, actor, key, content);
        if(!ids.isEmpty()) message=message.withAttachments(bindings.bind(caller,new BindingTarget(before.farmId(),Purpose.SUPPORT_TICKET_MESSAGE,before.id(),message.id()),ids));
        workflow.updateAndAudit(before, actor, "REPLY", before.status(), before.assignee());
        if (adminReply) {
            notifications.changed(before.id(), actor, Event.REPLY);
        } else {
            platformNotices.ticketReplied(before.id(), before.farmId(), content);
        }
        return message;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Message> messagesMember(UUID farm, UUID id, int page, int size) {
        UUID actor = guard.authorize(farm, false);
        tickets.findMine(farm, actor, id).orElseThrow(SupportTicketNotFoundException::new);
        return messages(new Caller(actor,farm,AccessChannel.TENANT),id, page, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public PageResponse<Message> messagesAdmin(UUID id, int page, int size) {
        Detail ticket=tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new);
        return messages(new Caller(adminActor(),ticket.farmId(),AccessChannel.ADMIN),id, page, size);
    }

    private PageResponse<Message> messages(Caller caller,UUID id, int page, int size) {
        PageResponse.validate(page, size);
        var rows=workflow.list(id,size,(long)page*size);
        var files=bindings.listForResources(caller,Purpose.SUPPORT_TICKET_MESSAGE,rows.stream().map(message -> message.id()).toList());
        return PageResponse.of(rows.stream().map(row->row.withAttachments(files.get(row.id()))).toList(), page, size, workflow.count(id));
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public Detail changeStatus(UUID id, ChangeStatus request) {
        UUID actor = adminActor();
        validate(request);
        State before = workflow.lockAdmin(id);
        if (!admins.lockActive(actor)) throw new AppException(ErrorCode.FORBIDDEN);
        requireVersion(before, request.expectedVersion());
        boolean allowed = switch (before.status()) {
            case OPEN -> request.status() == Status.IN_PROGRESS;
            case IN_PROGRESS -> request.status() == Status.RESOLVED;
            case RESOLVED -> request.status() == Status.IN_PROGRESS || request.status() == Status.CLOSED;
            case CLOSED -> false;
        };
        if (!allowed) throw new AppException(ErrorCode.CONFLICT, "Ticket status transition is not allowed");
        workflow.updateAndAudit(before, actor, "CHANGE_STATUS", request.status(), before.assignee());
        notifications.changed(before.id(), actor, Event.STATUS_CHANGED);
        return attachmentDetails.detail(tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new),new Caller(actor,before.farmId(),AccessChannel.ADMIN));
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public Detail assign(UUID id, Assign request) {
        UUID actor = adminActor();
        validate(request);
        State before = workflow.lockAdmin(id);
        var currentAdmins = admins.lockActive(actor, request.assignedAdminId());
        if (!currentAdmins.contains(actor)) throw new AppException(ErrorCode.FORBIDDEN);
        requireVersion(before, request.expectedVersion());
        requireOpen(before);
        if (!currentAdmins.contains(request.assignedAdminId())) throw new AppException(ErrorCode.INVALID_INPUT, "Assignee must be an active system administrator");
        if (request.assignedAdminId().equals(before.assignee())) throw new AppException(ErrorCode.CONFLICT, "Ticket is already assigned to this administrator");
        workflow.updateAndAudit(before, actor, "ASSIGN", before.status(), request.assignedAdminId());
        return attachmentDetails.detail(tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new),new Caller(actor,before.farmId(),AccessChannel.ADMIN));
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public Detail classify(UUID id, Classification request) {
        UUID actor = adminActor();
        validate(request);
        State state = workflow.lockAdmin(id);
        if (!admins.lockActive(actor)) throw new AppException(ErrorCode.FORBIDDEN);
        requireVersion(state, request.expectedVersion());
        requireOpen(state);
        // Read the classification only after acquiring the shared workflow's ticket lock.
        Detail before = tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new);
        if (before.category() == request.category() && before.priority() == request.priority()) {
            throw new AppException(ErrorCode.CONFLICT, "Ticket classification is unchanged");
        }
        workflow.updateClassificationAndAudit(before, actor, request.category(), request.priority());
        return attachmentDetails.detail(tickets.findAdmin(id).orElseThrow(SupportTicketNotFoundException::new),new Caller(actor,state.farmId(),AccessChannel.ADMIN));
    }

    private UUID adminActor() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof User actor) || !actor.isEnabled()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return actor.getId();
    }

    private void validate(Object request) {
        if (request == null || !validator.validate(request).isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT);
    }

    private void requireVersion(State before, long expected) {
        if (before.version()!=expected) throw new AppException(ErrorCode.CONFLICT, "Ticket was changed by another request");
    }

    private void requireOpen(State before) {
        if (before.status()==Status.CLOSED) throw new AppException(ErrorCode.CONFLICT, "Closed tickets are read-only");
    }

    private void requireResolved(State before) {
        if (before.status() != Status.RESOLVED) {
            throw new AppException(ErrorCode.CONFLICT, "Ticket is not awaiting confirmation");
        }
    }
}
