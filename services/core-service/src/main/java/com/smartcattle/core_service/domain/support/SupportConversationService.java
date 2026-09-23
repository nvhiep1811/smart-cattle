package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.support.SupportConversationDtos.Content;
import com.smartcattle.core_service.domain.support.SupportConversationDtos.Conversation;
import com.smartcattle.core_service.domain.support.SupportConversationDtos.Message;
import jakarta.validation.Validator;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SupportConversationService {
    private final CattleCommandGuard guard;
    private final SupportConversationRepository conversations;
    private final Validator validator;

    @Transactional
    public Conversation create(UUID farm, String key, Content request) {
        Content content = content(request);
        String commandKey = key(key);
        UUID opener = guard.authorize(farm, false);
        return guard.execute(farm, false, "POST", "/support-conversations", commandKey, content,
                Conversation.class, () -> conversations.create(farm, opener, commandKey, content));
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
        return send(before, sender, commandKey, content);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Message> messages(UUID farm, UUID id, int page, int size) {
        UUID opener = guard.authorize(farm, false);
        conversations.findMine(farm, opener, id).orElseThrow(SupportConversationNotFoundException::new);
        PageResponse.validate(page, size);
        return PageResponse.of(conversations.listMessages(id, size, (long) page * size), page, size,
                conversations.countMessages(id));
    }

    Message sendAdmin(UUID id, String key, Content request) {
        Content content = content(request);
        String commandKey = key(key);
        UUID sender = adminActor();
        SupportConversationRepository.State before = conversations.lockAdmin(id);
        return send(before, sender, commandKey, content);
    }

    private Message send(SupportConversationRepository.State before, UUID sender, String key, Content content) {
        var replay = conversations.replay(before.id(), sender, "MESSAGE", key);
        if (replay.isPresent()) {
            if (!replay.get().content().equals(content.content())) {
                throw new AppException(ErrorCode.CONFLICT, "Idempotency key was used with different content");
            }
            return replay.get();
        }
        return conversations.insertMessage(before, sender, "MESSAGE", key, content.content());
    }

    static Content content(Content request, Validator validator) {
        if (request == null || !validator.validate(request).isEmpty()
                || request.content().indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        String normalized = request.content().strip();
        if (normalized.isEmpty() || normalized.length() > 10000) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return new Content(normalized);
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
