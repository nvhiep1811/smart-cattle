package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.SharedCapsDto;
import com.smartcattle.core_service.domain.subscription.dto.FixedPlanDtos.UpdateSharedCapsRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence for global owner operational caps (active cattle, active farms, unique worker seats, AI window hours).
 */
@Repository
@RequiredArgsConstructor
public class SubscriptionSharedCapsRepository {
    private static final String SELECT_CAPS = """
            SELECT active_cattle_cap, farms_cap, worker_seats_cap, ai_window_hours, revision
            FROM subscription_shared_caps
            WHERE singleton = TRUE
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public SharedCapsDto getCurrent() {
        return jdbc.query(SELECT_CAPS, (rs, row) -> new SharedCapsDto(
                        rs.getInt("active_cattle_cap"),
                        rs.getInt("farms_cap"),
                        rs.getInt("worker_seats_cap"),
                        rs.getInt("ai_window_hours"),
                        rs.getLong("revision")))
                .stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("subscription_shared_caps singleton row is missing"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SharedCapsDto lockCurrent() {
        return jdbc.query(SELECT_CAPS + " FOR UPDATE", (rs, row) -> new SharedCapsDto(
                        rs.getInt("active_cattle_cap"),
                        rs.getInt("farms_cap"),
                        rs.getInt("worker_seats_cap"),
                        rs.getInt("ai_window_hours"),
                        rs.getLong("revision")))
                .stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("subscription_shared_caps singleton row is missing"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SharedCapsDto update(UpdateSharedCapsRequest request, UUID actor) {
        SharedCapsDto before = lockCurrent();
        if (before.revision() != request.expectedRevision()) {
            throw new AppException(ErrorCode.CONFLICT, "Shared operational caps were changed by another administrator");
        }
        int updated = jdbc.update("""
                UPDATE subscription_shared_caps
                SET active_cattle_cap = ?,
                    farms_cap = ?,
                    worker_seats_cap = ?,
                    ai_window_hours = ?,
                    revision = revision + 1,
                    updated_by = ?,
                    updated_at = CURRENT_TIMESTAMP
                WHERE singleton = TRUE AND revision = ?
                """,
                request.activeCattleCap(),
                request.farmsCap(),
                request.workerSeatsCap(),
                request.aiWindowHours(),
                actor,
                request.expectedRevision());
        if (updated != 1) {
            throw new AppException(ErrorCode.CONFLICT, "Shared operational caps were changed by another administrator");
        }
        SharedCapsDto after = getCurrent();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", before);
        detail.put("after", after);
        try {
            jdbc.update("""
                    INSERT INTO subscription_shared_cap_audit_logs(id, actor_id, action, detail)
                    VALUES (?, ?, 'UPDATE_SHARED_CAPS', ?::jsonb)
                    """, UUID.randomUUID(), actor, json.writeValueAsString(detail));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot encode shared caps audit detail", ex);
        }
        return after;
    }
}
