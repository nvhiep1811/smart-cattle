package com.smartcattle.core_service.domain.support.service;

import com.smartcattle.core_service.domain.support.spi.SupportNotices;
import com.smartcattle.core_service.domain.support.SupportTicketPolicy;
import com.smartcattle.core_service.domain.support.exception.SupportTicketNotFoundException;
import com.smartcattle.core_service.domain.support.repository.SupportTicketRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketWorkflowRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.CreateRequest;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Summary;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Quota;
import jakarta.validation.Validator;
import java.util.UUID;
import java.util.HashSet;
import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.LegacyCreate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SupportTicketService {
    private final FarmCommandGuard guard;
    private final SupportTicketRepository tickets;
    private final SupportTicketEmailPublisher emails;
    private final Validator validator;
    private final SupportTicketPolicy policy;
    private final SupportTicketWorkflowRepository workflow;
    private final AttachmentBindings bindings;
    private final SupportTicketAttachmentService attachmentDetails;
    private final SupportNotices platformNotices;

    @Transactional
    public Detail create(UUID farm, String key, CreateRequest request) {
        UUID creator = guard.authorize(farm, false);
        if (request == null || !validator.validate(request).isEmpty()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        boolean hasFiles=!request.attachmentIds().isEmpty();
        if(hasFiles!=(request.attachmentDraftId()!=null) || new HashSet<>(request.attachmentIds()).size()!=request.attachmentIds().size()
                || request.title().indexOf('\0')>=0 || request.content().indexOf('\0')>=0) throw new AppException(ErrorCode.INVALID_INPUT);
        CreateRequest normalized = new CreateRequest(request.title().strip(), request.content().strip(), request.category(), request.priority(),request.attachmentDraftId(),request.attachmentIds());
        Object canonical=hasFiles?normalized:new LegacyCreate(normalized.title(),normalized.content(),normalized.category(),normalized.priority());
        Caller caller=new Caller(creator,farm,AccessChannel.TENANT);
        // execute() holds the farm row lock, so the quota check and insert are serialized per farm;
        // an idempotent replay returns before the supplier and is never counted twice.
        Detail result=guard.executeSupport(farm, "/support-tickets", key, canonical, Detail.class,
                () -> {
                    if (tickets.countActive(farm, creator) >= policy.activeLimit()) {
                        throw new AppException(ErrorCode.SUPPORT_TICKET_QUOTA_EXCEEDED,
                                "You already have " + policy.activeLimit() + " open support tickets");
                    }
                    if (tickets.countCreatedToday(farm, creator) >= policy.dailyLimit()) {
                        throw new AppException(ErrorCode.SUPPORT_TICKET_QUOTA_EXCEEDED,
                                "Daily limit of " + policy.dailyLimit() + " support tickets reached");
                    }
                    Detail created = tickets.create(farm, creator, normalized);
                    if(hasFiles) {
                        var opening=workflow.insertOpening(created,key);
                        var files=bindings.bindDraft(caller,new BindingTarget(farm,Purpose.SUPPORT_TICKET_MESSAGE,created.id(),opening.id()),
                                normalized.attachmentDraftId(),normalized.attachmentIds());
                        created=created.withAttachments(files);
                    }
                    emails.created(created.id());
                    platformNotices.ticketCreated(created.id(), farm, normalized.title());
                    return created;
                });
        return attachmentDetails.detail(result,caller);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Quota quota(UUID farm) {
        UUID creator = guard.authorize(farm, false);
        return new Quota(tickets.countActive(farm, creator), policy.activeLimit(),
                tickets.countCreatedToday(farm, creator), policy.dailyLimit(), tickets.nextLocalMidnight());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Summary> list(UUID farm, Status status, int page, int size) {
        UUID creator = guard.authorize(farm, false);
        PageResponse.validate(page, size);
        return PageResponse.of(tickets.listMine(farm, creator, status, size, (long) page * size),
                page, size, tickets.countMine(farm, creator, status));
    }

    @Transactional(readOnly = true)
    public Detail get(UUID farm, UUID id) {
        UUID actor=guard.authorize(farm,false);
        return attachmentDetails.detail(tickets.findMine(farm,actor,id).orElseThrow(SupportTicketNotFoundException::new),new Caller(actor,farm,AccessChannel.TENANT));
    }
}
