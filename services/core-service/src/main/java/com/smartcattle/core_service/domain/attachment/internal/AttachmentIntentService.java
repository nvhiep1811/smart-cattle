package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftView;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.Metadata;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentModels.Manifest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Metadata-only transaction boundary. This class intentionally has no storage/provider dependency. */
@Service
@RequiredArgsConstructor
public class AttachmentIntentService {
    private static final Duration TTL = Duration.ofHours(24);
    private final AttachmentProperties properties;
    private final AttachmentAuthorizer authorizer;
    private final AttachmentRepository repository;
    private final ObjectMapper json;
    private final FarmSubscriptionAccess lifecycle;

    @Transactional
    public DraftView createDraft(Caller caller, String key, DraftRequest request) {
        requireEnabled(); validateKey(key);
        if (request == null) throw new AppException(ErrorCode.INVALID_INPUT);
        var scope = authorizer.authorizeDraft(caller, request.purpose());
        String hash = hash(request);
        var receipt = repository.receipt(scope.farmId(), caller.userId(), "DRAFT", key);
        if (receipt.isPresent()) {
            requireSame(receipt.get().requestHash(), hash);
            var draft = repository.draft(receipt.get().resultId(), false).orElseThrow();
            return new DraftView(draft.id(), draft.expiresAt());
        }
        // Same global lock as intent reservation: actor bounds cannot multiply across farms.
        requireNewIntent(scope);
        repository.lockCapacity(scope.farmId());
        var draft = repository.insertDraft(scope.farmId(), caller.userId(), request.purpose(), Instant.now().plus(TTL));
        repository.saveReceipt(scope.farmId(), caller.userId(), "DRAFT", key, hash, draft.id());
        return new DraftView(draft.id(), draft.expiresAt());
    }

    @Transactional
    public Metadata create(Caller caller, String key, IntentRequest request) {
        requireEnabled(); validateKey(key);
        request = normalize(request);
        var scope = authorizer.authorizeIntent(caller, request); // Authorization precedes receipt replay.
        String hash = hash(request);
        var receipt = repository.receipt(scope.farmId(), caller.userId(), "INTENT", key);
        if (receipt.isPresent()) {
            requireSame(receipt.get().requestHash(), hash);
            return metadata(repository.find(receipt.get().resultId(), false).orElseThrow());
        }
        requireNewIntent(scope);
        repository.lockCapacity(scope.farmId());
        repository.reserve(scope, request.expectedBytes(), properties);
        Instant expires = Instant.now().plus(TTL);
        if (scope.draftId() != null) {
            Instant draftExpiry = repository.draft(scope.draftId(), false).orElseThrow().expiresAt();
            if (draftExpiry.isBefore(expires)) expires = draftExpiry;
        }
        var manifest = repository.insert(scope, request, expires);
        repository.saveReceipt(scope.farmId(), caller.userId(), "INTENT", key, hash, manifest.id());
        return metadata(manifest);
    }

    @Transactional
    public Metadata get(Caller caller, UUID id) {
        requireEnabled(); authorizer.authorizeAccess(caller, id, false);
        return metadata(repository.find(id, false).orElseThrow());
    }

    @Transactional
    public Metadata cancel(Caller caller, UUID id) {
        requireEnabled();
        // Cancellation needs live read/ownership, not ability to send a new reply to a closed ticket.
        authorizer.authorizeAccess(caller, id, false);
        var before = repository.find(id, false).orElseThrow();
        repository.lockCapacity(before.scope().farmId());
        return metadata(repository.cancel(repository.find(id, true).orElseThrow()));
    }

    private Metadata metadata(Manifest manifest) {
        State state = manifest.state();
        if ((state == State.PENDING_UPLOAD || state == State.READY) && !manifest.expiresAt().isAfter(Instant.now())) state = State.EXPIRED;
        // Declared type is not represented as verified content; routes are not active until A6.
        return new Metadata(manifest.id(), state, manifest.fileName(), manifest.verifiedMediaType(), manifest.actualBytes(),
                manifest.expiresAt(), null, null, null);
    }

    private IntentRequest normalize(IntentRequest request) {
        if (request == null || request.fileName() == null || request.declaredMediaType() == null) throw new AppException(ErrorCode.INVALID_INPUT);
        String name = Normalizer.normalize(request.fileName().strip(), Normalizer.Form.NFC);
        if (name.isBlank() || name.length() > 180 || name.codePoints().anyMatch(code -> Character.isISOControl(code)
                || Character.getType(code) == Character.FORMAT) || name.contains("/") || name.contains("\\") || name.contains(":")) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid attachment file name");
        }
        String type = request.declaredMediaType().strip().toLowerCase(Locale.ROOT);
        String lower = name.toLowerCase(Locale.ROOT);
        long maxBytes = switch (type) {
            case "image/png" -> lower.endsWith(".png") ? 5 * 1024 * 1024 : 0;
            case "image/jpeg" -> lower.endsWith(".jpg") || lower.endsWith(".jpeg") ? 5 * 1024 * 1024 : 0;
            case "application/pdf" -> lower.endsWith(".pdf") ? 10 * 1024 * 1024 : 0;
            default -> 0;
        };
        if (request.expectedBytes() < 1 || request.expectedBytes() > maxBytes) throw new AppException(ErrorCode.INVALID_INPUT, "Invalid attachment type or byte count");
        return new IntentRequest(request.purpose(), request.parentId(), request.draftId(), name, type, request.expectedBytes());
    }

    private void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 128 || key.codePoints().anyMatch(Character::isISOControl)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Idempotency-Key (1..128 characters) is required");
        }
    }
    private String hash(Object request) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(request))); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 is unavailable", exception); }
    }
    private void requireSame(String stored, String actual) {
        if (!stored.equals(actual)) throw new AppException(ErrorCode.CONFLICT, "Idempotency key was used with a different request");
    }
    private void requireEnabled() {
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Attachments are disabled");
    }

    private void requireNewIntent(Scope scope) {
        Purpose purpose = scope.purpose();
        // Support is available in READ_ONLY; this enum is derived from the authorized real parent/draft.
        if (purpose == Purpose.SUPPORT_CONVERSATION_CREATE || purpose == Purpose.SUPPORT_TICKET_CREATE
                || purpose == Purpose.SUPPORT_CONVERSATION_MESSAGE || purpose == Purpose.SUPPORT_TICKET_MESSAGE) return;
        lifecycle.requireWriteAdmission(scope.farmId());
    }
}
