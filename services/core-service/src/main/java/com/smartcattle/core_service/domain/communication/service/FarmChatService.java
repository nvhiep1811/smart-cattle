package com.smartcattle.core_service.domain.communication.service;

import com.smartcattle.core_service.domain.communication.repository.FarmChatRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.Conversation;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.ConversationType;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.CreateCommand;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.CreateConversationRequest;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.Member;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.Message;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.MessageRequest;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Comparator;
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
public class FarmChatService {
    private final FarmCommandGuard guard;
    private final FarmChatRepository conversations;
    private final Validator validator;
    private final AttachmentBindings attachments;
    private final FarmSubscriptionAccess farmLifecycle;

    @Transactional
    public Conversation create(UUID farm, String key, CreateConversationRequest request) {
        User actor = requireChatUser();
        String commandKey = key(key);
        CreateCommand normalized = normalizeCreate(request);
        return guard.execute(farm, false, "POST", "/farm-chat/conversations", commandKey, normalized,
                Conversation.class, () -> {
                    UUID actorMembership = activeMembership(farm, actor.getId());
                    if (normalized.targetMembershipIds().contains(actorMembership)) {
                        throw new AppException(ErrorCode.INVALID_INPUT,
                                "The actor cannot be included in the target memberships");
                    }
                    List<UUID> validTargets = conversations.findValidTargetMemberships(
                            farm, normalized.targetMembershipIds());
                    if (!new HashSet<>(validTargets).equals(new HashSet<>(normalized.targetMembershipIds()))) {
                        throw new AppException(ErrorCode.FORBIDDEN,
                                "One or more target memberships are not active in this farm");
                    }
                    if (normalized.conversationType() == ConversationType.DIRECT) {
                        String pairKey = directPairKey(actorMembership, normalized.targetMembershipIds().getFirst());
                        if (conversations.existsDirectPair(farm, pairKey)) {
                            throw new AppException(ErrorCode.CONFLICT,
                                    "An active direct conversation already exists for this pair");
                        }
                    }
                    return conversations.create(farm, normalized, actor.getId(), actorMembership);
                });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Conversation> list(UUID farm, int page, int size) {
        UUID actor = authorize(farm);
        PageResponse.validate(page, size);
        UUID membership = activeMembership(farm, actor);
        return PageResponse.of(conversations.listMine(farm, membership, size, (long) page * size), page, size,
                conversations.countMine(farm, membership));
    }

    @Transactional(readOnly = true)
    public Conversation get(UUID farm, UUID id) {
        UUID actor = authorize(farm);
        UUID membership = activeMembership(farm, actor);
        return conversations.findMine(farm, membership, id)
                .orElseThrow(() -> new AppException(ErrorCode.FARM_CHAT_CONVERSATION_NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public List<Member> members(UUID farm, UUID id) {
        UUID actor = authorize(farm);
        UUID membership = activeMembership(farm, actor);
        conversations.findMine(farm, membership, id)
                .orElseThrow(() -> new AppException(ErrorCode.FARM_CHAT_CONVERSATION_NOT_FOUND));
        return conversations.listMembers(id);
    }

    @Transactional
    public Message send(UUID farm, UUID id, String key, MessageRequest request) {
        requireChatUser();
        String commandKey = key(key);
        String content = messageContent(request);
        List<UUID> ids = List.copyOf(request.attachmentIds());
        UUID actorId = guard.lock(farm, false);
        UUID senderMembership = activeMembership(farm, actorId);
        FarmChatRepository.State state = conversations.lockMine(farm, id, senderMembership);
        Caller caller = new Caller(actorId, farm, AccessChannel.TENANT);
        var replay = conversations.replay(id, senderMembership, commandKey);
        if (replay.isPresent()) {
            Message previous = replay.get().withAttachments(attachments.listForResources(caller, Purpose.FARM_CHAT_MESSAGE,
                    List.of(replay.get().id())).get(replay.get().id()));
            return replayOrConflict(previous, content, ids);
        }
        farmLifecycle.requireWriteAdmission(farm);
        Message message = conversations.insertMessage(state, senderMembership, commandKey, content);
        if (ids.isEmpty()) return message;
        return message.withAttachments(attachments.bind(caller, new BindingTarget(farm, Purpose.FARM_CHAT_MESSAGE, id, message.id()), ids));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Message> messages(UUID farm, UUID id, int page, int size) {
        UUID actor = authorize(farm);
        PageResponse.validate(page, size);
        UUID membership = activeMembership(farm, actor);
        conversations.findMine(farm, membership, id)
                .orElseThrow(() -> new AppException(ErrorCode.FARM_CHAT_CONVERSATION_NOT_FOUND));
        List<Message> rows = conversations.listMessages(id, size, (long) page * size);
        var files = attachments.listForResources(new Caller(actor, farm, AccessChannel.TENANT), Purpose.FARM_CHAT_MESSAGE,
                rows.stream().map(message -> message.id()).toList());
        return PageResponse.of(rows.stream().map(row -> row.withAttachments(files.get(row.id()))).toList(), page, size,
                conversations.countMessages(id));
    }

    private CreateCommand normalizeCreate(CreateConversationRequest request) {
        if (request == null || request.conversationType() == null || request.memberMembershipIds() == null
                || request.memberMembershipIds().isEmpty()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        int targetCount = request.memberMembershipIds().size();
        if (request.conversationType() == ConversationType.DIRECT && targetCount != 1) {
            throw new AppException(ErrorCode.INVALID_INPUT, "A direct conversation requires one target membership");
        }
        if (request.conversationType() == ConversationType.GROUP && (targetCount < 1 || targetCount > 49)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "A group must contain between 2 and 50 members");
        }
        List<UUID> targetMemberships = new ArrayList<>(request.memberMembershipIds());
        if (targetMemberships.stream().anyMatch(id -> id == null)
                || new HashSet<>(targetMemberships).size() != targetMemberships.size()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Target memberships must be unique and non-null");
        }
        targetMemberships.sort(Comparator.naturalOrder());

        String title = normalizeTitle(request.conversationType(), request.title());
        String initialMessage = normalizeOptionalMessage(request.initialMessage());
        return new CreateCommand(request.conversationType(), title, targetMemberships, initialMessage);
    }

    private String normalizeTitle(ConversationType type, String value) {
        if (value != null && value.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        String normalized = value == null ? null : value.strip();
        if (type == ConversationType.DIRECT) {
            if (normalized != null && !normalized.isEmpty()) {
                throw new AppException(ErrorCode.INVALID_INPUT, "Direct conversations cannot have a title");
            }
            return null;
        }
        if (normalized == null || normalized.isEmpty() || normalized.length() > 160) {
            throw new AppException(ErrorCode.INVALID_INPUT, "A group title must contain 1 to 160 characters");
        }
        return normalized;
    }

    private String normalizeOptionalMessage(String value) {
        if (value == null) {
            return null;
        }
        if (value.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        String normalized = value.strip();
        if (normalized.isEmpty() || normalized.length() > 10000) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Message content must contain 1 to 10000 characters");
        }
        return normalized;
    }

    private String messageContent(MessageRequest request) {
        if (request == null || !validator.validate(request).isEmpty()
                || new HashSet<>(request.attachmentIds()).size() != request.attachmentIds().size()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        String content = request.content();
        if (content == null || content.isBlank()) {
            if (request.attachmentIds().isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT);
            return "";
        }
        return normalizeOptionalMessage(content);
    }

    private String key(String value) {
        if (value == null || value.isBlank() || value.length() > 128 || value.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Idempotency-Key (1..128 characters) is required");
        }
        return value;
    }

    private UUID authorize(UUID farm) {
        requireChatUser();
        UUID actor = guard.authorize(farm, false);
        activeMembership(farm, actor);
        return actor;
    }

    private UUID activeMembership(UUID farm, UUID userId) {
        return conversations.findActiveMembership(farm, userId)
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    private User requireChatUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User user) || !user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (user.getPlatformRole() == PlatformRole.SUPER_ADMIN) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return user;
    }

    private String directPairKey(UUID actorMembership, UUID targetMembership) {
        return List.of(actorMembership, targetMembership).stream()
                .sorted(Comparator.naturalOrder())
                .map(id -> id.toString())
                .reduce((left, right) -> left + ":" + right)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT));
    }

    private Message replayOrConflict(Message replayed, String content, List<UUID> ids) {
        if (!replayed.content().equals(content) || !replayed.attachments().stream().map(file -> file.id()).toList().equals(ids)) {
            throw new AppException(ErrorCode.CONFLICT, "Idempotency key was used with different content");
        }
        return replayed;
    }
}
