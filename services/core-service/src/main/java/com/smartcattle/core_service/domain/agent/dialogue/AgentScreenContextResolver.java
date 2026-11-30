package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ScreenContext;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves optional active-screen UUIDs into verified, non-PII planner hints.
 * Enforces strict multi-tenant BOLA (and assignee ownership for field workers) before any AI call is admitted.
 */
@Component
@RequiredArgsConstructor
class AgentScreenContextResolver {
    private static final int MAX_LABEL_LENGTH = 64;
    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    List<String> resolve(UUID farmId, UUID membershipId, boolean owner, ScreenContext context) {
        if (context == null || context.isEmpty()) {
            return List.of();
        }
        if (farmId == null || membershipId == null) {
            throw forbidden();
        }
        List<String> hints = new ArrayList<>(3);
        if (context.cattleId() != null) {
            List<String> rows = jdbc.query("""
                    SELECT c.code, b.name
                    FROM cattle c
                    LEFT JOIN barns b ON b.id = c.barn_id AND b.farm_id = c.farm_id
                    WHERE c.farm_id = ? AND c.id = ? AND c.deleted_at IS NULL
                    """, (rs, n) -> {
                String code = sanitize(rs.getString(1));
                String barn = sanitize(rs.getString(2));
                StringBuilder entry = new StringBuilder("cattle[code=").append(code)
                        .append(", id=").append(context.cattleId());
                if (barn != null) entry.append(", barn=").append(barn);
                return entry.append(']').toString();
            }, farmId, context.cattleId());
            if (rows.isEmpty()) {
                throw forbidden();
            }
            hints.add(rows.getFirst());
        }
        if (context.barnId() != null) {
            List<String> rows = jdbc.query("""
                    SELECT name FROM barns WHERE farm_id = ? AND id = ?
                    """, (rs, n) -> "barn[name=" + sanitize(rs.getString(1))
                    + ", id=" + context.barnId() + "]", farmId, context.barnId());
            if (rows.isEmpty()) {
                throw forbidden();
            }
            hints.add(rows.getFirst());
        }
        if (context.taskId() != null) {
            List<TaskRow> rows = jdbc.query("""
                    SELECT title, assigned_membership_id
                    FROM work_tasks
                    WHERE farm_id = ? AND id = ?
                    """, (rs, n) -> new TaskRow(rs.getString(1), rs.getObject(2, UUID.class)),
                    farmId, context.taskId());
            if (rows.isEmpty()) {
                throw forbidden();
            }
            TaskRow row = rows.getFirst();
            if (!owner && !membershipId.equals(row.assignedMembershipId())) {
                throw forbidden();
            }
            String title = sanitize(row.title());
            hints.add(title != null
                    ? "work_task[title=" + title + ", id=" + context.taskId() + "]"
                    : "work_task[id=" + context.taskId() + "]");
        }
        return List.copyOf(hints);
    }

    private record TaskRow(String title, UUID assignedMembershipId) { }

    private static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) return null;
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch >= 0x20 && ch != 0x7F && ch != '[' && ch != ']') {
                cleaned.append(ch);
            }
        }
        String trimmed = cleaned.toString().strip();
        if (trimmed.isEmpty()) return null;
        return trimmed.length() <= MAX_LABEL_LENGTH ? trimmed : trimmed.substring(0, MAX_LABEL_LENGTH);
    }

    private static AppException forbidden() {
        return new AppException(ErrorCode.FORBIDDEN, "Screen context resource is not accessible");
    }
}
