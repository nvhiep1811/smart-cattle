package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.domain.attachment.api.AttachmentIntentAccess;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentModels.Draft;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** No caller IDs, tenant headers or cached platform authorities are trusted as proof. */
@Component
@RequiredArgsConstructor
public class AttachmentAuthorizer implements AttachmentIntentAccess {
    private final AttachmentRepository attachments;
    private final AttachmentMessageRegistry messages;
    private final FarmCommandGuard guard;
    private final JdbcTemplate jdbc;
    private final AttachmentPurposeRegistry purposes;

    public Scope authorizeIntent(Caller caller, IntentRequest request) {
        requireActor(caller);
        if (request == null || request.purpose() == null
                || (request.parentId() == null) == (request.draftId() == null)) throw new AppException(ErrorCode.INVALID_INPUT);
        if ((request.purpose().isPhotoEvidence() || request.purpose() == Purpose.LOT_DOCUMENT) && !purposes.handles(request.purpose())) throw new AppException(ErrorCode.FORBIDDEN);
        if (request.purpose().isPhotoEvidence() && request.declaredMediaType()!=null
                && !"image/png".equals(request.declaredMediaType()) && !"image/jpeg".equals(request.declaredMediaType())) throw new AppException(ErrorCode.INVALID_INPUT);
        if (request.purpose().isLotPaper() && request.declaredMediaType()!=null
                && !"image/png".equals(request.declaredMediaType()) && !"image/jpeg".equals(request.declaredMediaType())
                && !"application/pdf".equals(request.declaredMediaType())) throw new AppException(ErrorCode.INVALID_INPUT);
        if (request.purpose().isCreate()) {
            if (caller.channel() == AccessChannel.ADMIN) throw new AppException(ErrorCode.FORBIDDEN);
            if (request.draftId() == null) throw new AppException(ErrorCode.INVALID_INPUT);
            Draft draft = attachments.draft(request.draftId(), false).orElseThrow(this::notFound);
            lockFarm(caller, draft.farmId());
            draft = attachments.draft(request.draftId(), true).orElseThrow(this::notFound);
            requireDraftOwner(caller, draft);
            if (draft.purpose() != request.purpose()) throw new AppException(ErrorCode.INVALID_INPUT);
            if (draft.consumedAt() != null || !draft.expiresAt().isAfter(Instant.now())) throw new AppException(ErrorCode.CONFLICT, "Attachment draft is no longer usable");
            return new Scope(draft.farmId(), caller.userId(), request.purpose(), null, draft.id());
        }
        if (request.parentId() == null) throw new AppException(ErrorCode.INVALID_INPUT);
        if (caller.channel() == AccessChannel.ADMIN && !request.purpose().isSupportMessage()) throw new AppException(ErrorCode.FORBIDDEN);
        UUID farm = purposes.handles(request.purpose()) ? purposes.require(request.purpose()).farm(request.parentId())
                : messages.access(request.purpose()).farm(request.purpose(),request.parentId());
        Scope scope = new Scope(farm, caller.userId(), request.purpose(), request.parentId(), null);
        lockFarm(caller, farm);
        authorizeParent(caller, scope, true);
        return scope;
    }

    Scope authorizeDraft(Caller caller, Purpose purpose) {
        requireActor(caller);
        if (caller.channel() != AccessChannel.TENANT) throw new AppException(ErrorCode.FORBIDDEN);
        if (purpose == null || !purpose.isCreate()) throw new AppException(ErrorCode.INVALID_INPUT);
        lockFarm(caller, caller.farmId());
        return new Scope(caller.farmId(), caller.userId(), purpose, null, null);
    }

    void authorizeChatRead(Caller caller) {
        requireActor(caller);
        if (caller.channel() != AccessChannel.TENANT) throw new AppException(ErrorCode.FORBIDDEN);
        if (!guard.authorize(caller.farmId(), false).equals(caller.userId())) throw new AppException(ErrorCode.FORBIDDEN);
        // The batch query additionally checks live participant/farm/membership/user for every resource.
    }

    void authorizeSupportRead(Caller caller) {
        requireActor(caller);
        if (caller.channel() == AccessChannel.TENANT
                && !guard.authorize(caller.farmId(), false).equals(caller.userId())) throw new AppException(ErrorCode.FORBIDDEN);
        // Admin keeps the existing support-history read permission, including inactive farms.
        // The resource batch query still verifies the exact conversation/opener for tenants.
    }

    Scope lockSupportTicket(Caller caller,UUID ticket) {
        requireActor(caller);
        var owner=messages.access(Purpose.SUPPORT_TICKET_MESSAGE);
        UUID farm=owner.farm(Purpose.SUPPORT_TICKET_MESSAGE,ticket);
        lockFarm(caller,farm);
        Scope scope=new Scope(farm,caller.userId(),Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
        // Lock and authorize the real parent, but defer status checks until after bound-link replay.
        owner.authorizeParent(caller,scope,false);
        return scope;
    }

    public void authorizeAccess(Caller caller, UUID attachmentId, boolean write) {
        requireActor(caller);
        if (attachmentId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        var manifest = attachments.find(attachmentId, false).orElseThrow(this::notFound);
        Scope scope = manifest.scope();
        if (caller.channel() == AccessChannel.ADMIN && !scope.purpose().isSupportMessage()) throw new AppException(ErrorCode.FORBIDDEN);
        lockFarm(caller, scope.farmId());
        // Resource-specific BOUND link authorization is installed in A4/A5, never guessed here.
        if (manifest.state() == State.BOUND || !scope.uploaderId().equals(caller.userId())) throw new AppException(ErrorCode.FORBIDDEN);
        if (scope.draftId() != null) {
            Draft draft = attachments.draft(scope.draftId(), true).orElseThrow(this::notFound);
            requireDraftOwner(caller, draft);
            if (write && (draft.consumedAt() != null || !draft.expiresAt().isAfter(Instant.now()))) throw new AppException(ErrorCode.CONFLICT);
        } else authorizeParent(caller, scope, write);
    }

    private void authorizeParent(Caller caller, Scope scope, boolean write) {
        if (purposes.handles(scope.purpose())) purposes.require(scope.purpose()).authorizeParent(caller,scope,write);
        else messages.access(scope.purpose()).authorizeParent(caller,scope,write);
    }

    public void authorizeBoundExtension(Caller caller, Scope scope, UUID attachment) {
        requireActor(caller);
        if(caller.channel()!=AccessChannel.TENANT) throw new AppException(ErrorCode.FORBIDDEN);
        lockFarm(caller,scope.farmId());
        purposes.require(scope.purpose()).authorizeBound(caller,scope,attachment);
    }

    private void lockFarm(Caller caller, UUID farm) {
        if (farm == null) throw new AppException(ErrorCode.INVALID_INPUT);
        if (caller.channel() == AccessChannel.TENANT) {
            if (!farm.equals(caller.farmId())) throw new AppException(ErrorCode.FORBIDDEN);
            if (!guard.lock(farm, false).equals(caller.userId())) throw new AppException(ErrorCode.FORBIDDEN);
        } else {
            var farms = jdbc.query("SELECT status FROM farms WHERE id=? FOR UPDATE", (row, number) -> row.getString(1), farm);
            if (farms.isEmpty()) throw notFound();
            if (!"ACTIVE".equals(farms.getFirst())) throw new AppException(ErrorCode.FORBIDDEN);
        }
        requireActor(caller); // Fresh SQL after lock contention, not a cached JPA entity.
    }

    private void requireActor(Caller caller) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || !(authentication.getPrincipal() instanceof User user)) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (caller == null || caller.userId() == null || caller.channel() == null || !user.getId().equals(caller.userId())) throw new AppException(ErrorCode.FORBIDDEN);
        boolean allowed = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND enabled=true AND email_verified=true
                    AND ((?='ADMIN' AND platform_role='SUPER_ADMIN') OR (?='TENANT' AND platform_role IS NULL)))
                """, Boolean.class, caller.userId(), caller.channel().name(), caller.channel().name()));
        if (!allowed) throw new AppException(ErrorCode.FORBIDDEN);
    }

    private void requireDraftOwner(Caller caller, Draft draft) {
        if (!draft.farmId().equals(caller.farmId()) || !draft.uploaderId().equals(caller.userId())) throw notFound();
    }
    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND); }
}
