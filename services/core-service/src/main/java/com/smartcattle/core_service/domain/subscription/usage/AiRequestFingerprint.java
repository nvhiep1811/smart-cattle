package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** Hashes normalized input, never stores content in the operation ledger. */
public final class AiRequestFingerprint {
    private AiRequestFingerprint() {}

    public static String agent(AiOperationKind kind, UUID target, String normalizedContent) {
        if (kind == null || kind.meter() == AiUsageDtos.AiMeter.VISION || target == null || normalizedContent == null) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return digest(kind.name(), target.toString(), normalizedContent);
    }

    public static String vision(UUID cattle, String imageSha256, String mediaType, String normalizedNote) {
        if (cattle == null || imageSha256 == null || !imageSha256.matches("[a-f0-9]{64}") || mediaType == null) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return digest(AiOperationKind.VISION_PREVIEW.name(), cattle.toString(), imageSha256,
                mediaType, normalizedNote == null ? "" : normalizedNote);
    }

    /** An intake cow's skin photo, by its intake line (the cow is not in the herd yet). */
    public static String intakeScan(UUID line, String imageSha256, String mediaType) {
        if (line == null || imageSha256 == null || !imageSha256.matches("[a-f0-9]{64}") || mediaType == null) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return digest(AiOperationKind.INTAKE_SCAN.name(), line.toString(), imageSha256, mediaType);
    }

    public static String agentDelegatedDraft(UUID conversationId, String normalizedContent) {
        if (conversationId == null || normalizedContent == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return digest("worker-owner-v1", "OWNER", AiOperationKind.AGENT_DRAFT.name(), conversationId.toString(), normalizedContent);
    }

    private static String digest(String... fields) {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                hash.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                hash.update(bytes);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is required by the runtime");
        }
    }
}
