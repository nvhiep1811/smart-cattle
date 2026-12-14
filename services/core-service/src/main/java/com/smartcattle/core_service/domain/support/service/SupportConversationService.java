package com.smartcattle.core_service.domain.support.service;

import com.smartcattle.core_service.domain.support.spi.SupportNotices;
import com.smartcattle.core_service.domain.support.exception.SupportConversationNotFoundException;
import com.smartcattle.core_service.domain.support.repository.SupportConversationRepository;
import com.smartcattle.core_service.domain.support.repository.SupportAdminRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;
import com.smartcattle.core_service.domain.attachment.api.AttachmentIntentAccess;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Content;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.CreateContent;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.LegacyContent;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Conversation;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Message;
import jakarta.validation.Validator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SupportConversationService {
    private final FarmCommandGuard guard;
    private final SupportConversationRepository conversations;
    private final SupportAdminRepository admins;
    private final Validator validator;
    private final AttachmentBindings attachments;
    private final AttachmentIntentAccess attachmentAuthorizer;
    private final SupportNotices platformNotices;

    @Transactional
    public Conversation create(UUID farm, String key, Content request) {
        if (request == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return create(farm, key, new CreateContent(request.content(), null, request.attachmentIds()));
    }

    @Transactional
    public Conversation create(UUID farm, String key, CreateContent request) {
        if (request == null || !validator.validate(request).isEmpty()
                || request.content().indexOf('\0') >= 0
                || new HashSet<>(request.attachmentIds()).size() != request.attachmentIds().size()
                || (request.attachmentDraftId() == null) != request.attachmentIds().isEmpty()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        CreateContent normalized = new CreateContent(request.content().strip(), request.attachmentDraftId(), List.copyOf(request.attachmentIds()));
        if (normalized.content().isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT);
        String commandKey = key(key);
        UUID opener = guard.authorize(farm, false);
        Caller caller = new Caller(opener, farm, AccessChannel.TENANT);
        Object canonical = normalized.attachmentIds().isEmpty() ? new LegacyContent(normalized.content()) : normalized;
        Conversation result = guard.executeSupport(farm, "/support-conversations", commandKey, canonical,
                Conversation.class, () -> {
                    Conversation created = conversations.create(farm, opener, commandKey, new Content(normalized.content()));
                    platformNotices.conversationMessage(created.id(), farm, normalized.content());
                    if (!normalized.attachmentIds().isEmpty()) {
                        Message opening = conversations.replay(created.id(), opener, "CREATE", commandKey).orElseThrow();
                        attachments.bindDraft(caller, new BindingTarget(farm, Purpose.SUPPORT_CONVERSATION_MESSAGE,
                                created.id(), opening.id()), normalized.attachmentDraftId(), normalized.attachmentIds());
                    }
                    return created;
                });
        if (!normalized.attachmentIds().isEmpty()) {
            // Live resource auth follows receipt replay; consumed/expired draft preconditions run only in the action.
            conversations.findMine(farm, opener, result.id()).orElseThrow(SupportConversationNotFoundException::new);
            Message opening = conversations.replay(result.id(), opener, "CREATE", commandKey).orElseThrow(SupportConversationNotFoundException::new);
            attachments.listForResources(caller, Purpose.SUPPORT_CONVERSATION_MESSAGE, List.of(opening.id()));
        }
        return result;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Conversation> list(UUID farm, int page, int size) {
        UUID opener = guard.authorize(farm, false);
        PageResponse.validate(page, size);
        return PageResponse.of(conversations.listMine(farm, opener, size, (long) page * size), page, size,
                conversations.countMine(farm, opener));
    }

    @Transactional(readOnly = true)
    public Conversation get(UUID farm, UUID id) {
        return conversations.findMine(farm, guard.authorize(farm, false), id)
                .orElseThrow(SupportConversationNotFoundException::new);
    }

    @Transactional
    public Message send(UUID farm, UUID id, String key, Content request) {
        Content content = content(request);
        String commandKey = key(key);
        UUID sender = guard.lock(farm, false);
        SupportConversationRepository.State before = conversations.lockMine(id, farm, sender);
        return send(before, sender, commandKey, content, AccessChannel.TENANT);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Message> messages(UUID farm, UUID id, int page, int size) {
        UUID opener = guard.authorize(farm, false);
        conversations.findMine(farm, opener, id).orElseThrow(SupportConversationNotFoundException::new);
        PageResponse.validate(page, size);
        return PageResponse.of(messageFiles(new Caller(opener, farm, AccessChannel.TENANT),
                conversations.listMessages(id, size, (long) page * size)), page, size,
                conversations.countMessages(id));
    }

    Message sendAdmin(UUID id, String key, Content request) {
        Content content = content(request);
        String commandKey = key(key);
        UUID sender = adminActor();
        if (!content.attachmentIds().isEmpty()) {
            // For the new attachment path acquire farm before parent, not a lock upgrade after parent.
            attachmentAuthorizer.authorizeIntent(new Caller(sender, null, AccessChannel.ADMIN),
                    new IntentRequest(Purpose.SUPPORT_CONVERSATION_MESSAGE, id, null, null, null, 0));
        }
        SupportConversationRepository.State before = conversations.lockAdmin(id);
        if (!admins.lockActive(sender)) throw new AppException(ErrorCode.FORBIDDEN);
        return send(before, sender, commandKey, content, AccessChannel.ADMIN);
    }

    private Message send(SupportConversationRepository.State before, UUID sender, String key, Content content, AccessChannel channel) {
        Caller caller = new Caller(sender, before.farmId(), channel);
        var replay = conversations.replay(before.id(), sender, "MESSAGE", key);
        if (replay.isPresent()) {
            Message previous = messageFiles(caller, List.of(replay.get())).getFirst();
            if (!previous.content().equals(content.content())
                    || !previous.attachments().stream().map(file -> file.id()).toList().equals(content.attachmentIds())) {
                throw new AppException(ErrorCode.CONFLICT, "Idempotency key was used with different content");
            }
            return previous;
        }
        Message message = conversations.insertMessage(before, sender, "MESSAGE", key, content.content());
        if (channel == AccessChannel.TENANT) {
            platformNotices.conversationMessage(before.id(), before.farmId(), content.content());
        }
        if (content.attachmentIds().isEmpty()) return message;
        return message.withAttachments(attachments.bind(caller, new BindingTarget(before.farmId(),
                Purpose.SUPPORT_CONVERSATION_MESSAGE, before.id(), message.id()), content.attachmentIds()));
    }

    List<Message> messageFiles(Caller caller, List<Message> rows) {
        var files = attachments.listForResources(caller, Purpose.SUPPORT_CONVERSATION_MESSAGE, rows.stream().map(message -> message.id()).toList());
        return rows.stream().map(row -> row.withAttachments(files.get(row.id()))).toList();
    }

    Caller adminCaller() { return new Caller(adminActor(), null, AccessChannel.ADMIN); }

    static Content content(Content request, Validator validator) {
        if (request == null || !validator.validate(request).isEmpty()
                || new HashSet<>(request.attachmentIds()).size() != request.attachmentIds().size()
                || (request.content() != null && request.content().indexOf('\0') >= 0)) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        String normalized = request.content() == null ? "" : request.content().strip();
        if ((normalized.isEmpty() && request.attachmentIds().isEmpty()) || normalized.length() > 10000) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return new Content(normalized, List.copyOf(request.attachmentIds()));
    }

    static String key(String key) {
        if (key == null || key.isBlank() || key.length() > 128 || key.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return key;
    }

    private Content content(Content request) {
        return content(request, validator);
    }

    private UUID adminActor() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof User user) || !user.isEnabled()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return user.getId();
    }
}
