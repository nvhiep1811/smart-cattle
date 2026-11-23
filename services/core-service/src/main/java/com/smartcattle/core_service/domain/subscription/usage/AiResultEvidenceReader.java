package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository.Operation;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Trusted internal SQL boundary. No latest-message heuristics, provider calls or arbitrary actor input. */
@Component
@RequiredArgsConstructor
public class AiResultEvidenceReader {
    private final JdbcTemplate jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    Optional<AiResultRef> find(Operation operation, Clock clock) {
        if (operation.kind() == AiOperationKind.INTAKE_SCAN) return intakeScan(operation);
        if (operation.kind() != AiOperationKind.VISION_PREVIEW) return agent(operation);
        var rows = jdbc.query("""
                SELECT p.state,p.expires_at,p.result::text FROM diagnosis_previews p
                WHERE p.id=? AND p.farm_id=? AND p.created_by=? AND p.cattle_id=?
                    AND p.storage_state='READY' AND p.state IN ('PENDING_SAVE','SAVING','SAVED')
                FOR SHARE OF p
                """, (r, n) -> new PreviewEvidence(r.getString("state"), r.getTimestamp("expires_at").toInstant(), r.getString("result")),
                operation.id(), operation.farm(), operation.actor(), operation.target());
        if (rows.isEmpty()) return Optional.empty();
        var row = rows.getFirst();
        if (!"SAVED".equals(row.state()) && !clock.instant().isBefore(row.expiresAt())) return Optional.empty();
        if (!validVision(row.result())) return Optional.empty();
        if ("SAVED".equals(row.state()) && !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM diagnosis_records WHERE preview_id=? AND farm_id=? AND cattle_id=?)
                """, Boolean.class, operation.id(), operation.farm(), operation.target()))) return Optional.empty();
        return Optional.of(new AiResultRef(AiOperationKind.VISION_PREVIEW, operation.id(), null, null, null));
    }

    /** An intake scan is written with its operation's id, by the person who took it, on the line it was taken for. */
    private Optional<AiResultRef> intakeScan(Operation operation) {
        var rows = jdbc.query("SELECT id FROM intake_line_scans WHERE id=? AND farm_id=? AND taken_by=? AND line_id=? FOR SHARE",
                (r, n) -> r.getObject(1, UUID.class), operation.id(), operation.farm(), operation.actor(), operation.target());
        return rows.isEmpty() ? Optional.empty()
                : Optional.of(new AiResultRef(AiOperationKind.INTAKE_SCAN, operation.id(), null, null, null));
    }

    private Optional<AiResultRef> agent(Operation operation) {
        // Live operations cannot carry Agent refs (V77); successful writes are atomic with their ledger row.
        var ref = operation.result();
        if (ref == null || ref.kind() != operation.kind()) return Optional.empty();
        var messages = jdbc.query("""
                SELECT m.id FROM agent_messages m JOIN agent_conversations c ON c.id=m.conversation_id AND c.farm_id=m.farm_id
                WHERE m.id=? AND m.farm_id=? AND c.created_by=? AND c.id=? AND m.role='ASSISTANT'
                    AND m.reply_kind IS DISTINCT FROM 'FAILURE' AND (?=true OR m.reply_kind IS NOT NULL)
                FOR SHARE OF m,c
                """, (r, n) -> r.getObject(1, UUID.class), ref.resourceId(), operation.farm(), operation.actor(), operation.target(),
                operation.kind() == AiOperationKind.AGENT_DRAFT);
        if (messages.isEmpty()) return Optional.empty();
        if (ref.proposalId() != null && jdbc.query("""
                SELECT id FROM agent_action_proposals WHERE id=? AND farm_id=? AND created_by=? AND conversation_id=? FOR SHARE
                """, (r, n) -> r.getObject(1, UUID.class), ref.proposalId(), operation.farm(), operation.actor(), operation.target()).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(ref);
    }

    private boolean validVision(String body) {
        if (body == null || body.length() > 1048576) return false;
        try {
            var root = json.readTree(body);
            if (root == null || !root.isObject() || root.get("confidence") == null || !root.get("confidence").isNumber()
                    || root.get("processingTimeMs") == null || !root.get("processingTimeMs").isNumber()
                    || root.get("isHealthy") == null || !root.get("isHealthy").isBoolean()) return false;
            for (String field : new String[]{"predictedLabel", "modelVersion", "diseaseName", "description", "disclaimer"}) {
                if (root.get(field) == null || !root.get(field).isString()) return false;
            }
            var result = json.readValue(body, VisionResult.class);
            return result != null && result.predictedLabel() != null && Double.isFinite(result.confidence())
                    && result.confidence() >= 0 && result.confidence() <= 100
                    && Double.isFinite(result.processingTimeMs()) && result.processingTimeMs() >= 0
                    && result.isHealthy() == (result.predictedLabel() == VisionResult.Label.HEALTHY)
                    && text(result.modelVersion()) && result.modelVersion().length() <= 100
                    && text(result.diseaseName()) && text(result.description()) && text(result.disclaimer());
        } catch (JacksonException | IllegalArgumentException invalid) { return false; }
    }

    private boolean text(String value) { return value != null && !value.isBlank(); }
    private record PreviewEvidence(String state, Instant expiresAt, String result) {}
}
