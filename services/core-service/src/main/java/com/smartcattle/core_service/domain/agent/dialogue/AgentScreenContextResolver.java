package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ScreenContext;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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
    private final AgentScreenContextRepository repository;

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
            var row = repository.findCattle(farmId, context.cattleId()).orElseThrow(AgentScreenContextResolver::forbidden);
            String code = sanitize(row.code());
            String barn = sanitize(row.barnName());
            StringBuilder entry = new StringBuilder("cattle[code=").append(code)
                    .append(", id=").append(context.cattleId());
            if (barn != null) entry.append(", barn=").append(barn);
            hints.add(entry.append(']').toString());
        }
        if (context.barnId() != null) {
            String name = repository.findBarnName(farmId, context.barnId())
                    .orElseThrow(AgentScreenContextResolver::forbidden);
            hints.add("barn[name=" + sanitize(name) + ", id=" + context.barnId() + "]");
        }
        if (context.taskId() != null) {
            var row = repository.findTask(farmId, context.taskId()).orElseThrow(AgentScreenContextResolver::forbidden);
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
