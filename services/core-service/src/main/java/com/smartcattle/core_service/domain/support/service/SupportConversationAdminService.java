package com.smartcattle.core_service.domain.support.service;

import com.smartcattle.core_service.domain.support.exception.SupportConversationNotFoundException;
import com.smartcattle.core_service.domain.support.repository.SupportConversationRepository;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Content;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Conversation;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Message;
import jakarta.validation.Validator;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class SupportConversationAdminService {
    private final SupportConversationRepository conversations;
    private final SupportConversationService service;
    private final Validator validator;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Conversation> list(UUID farm, int page, int size) {
        PageResponse.validate(page, size);
        return PageResponse.of(conversations.listAdmin(farm, size, (long) page * size), page, size,
                conversations.countAdmin(farm));
    }

    @Transactional(readOnly = true)
    public Conversation get(UUID id) {
        return conversations.findAdmin(id).orElseThrow(SupportConversationNotFoundException::new);
    }

    @Transactional
    public Message send(UUID id, String key, Content request) {
        SupportConversationService.key(key);
        SupportConversationService.content(request, validator);
        return service.sendAdmin(id, key, request);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Message> messages(UUID id, int page, int size) {
        conversations.findAdmin(id).orElseThrow(SupportConversationNotFoundException::new);
        PageResponse.validate(page, size);
        return PageResponse.of(service.messageFiles(service.adminCaller(), conversations.listMessages(id, size, (long) page * size)), page, size,
                conversations.countMessages(id));
    }
}
