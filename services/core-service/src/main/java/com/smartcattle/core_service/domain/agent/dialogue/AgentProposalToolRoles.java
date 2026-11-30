package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Closed SELF-proposal role metadata only; not read, delegation or human approval authority. */
final class AgentProposalToolRoles {
    /** Workers report through owner-reviewed field workflows (readings, self-report, field requests), never direct AI writes. */
    private static final Map<String, Boolean> OWNER_ONLY = Map.of(
            "care_schedule.create", true,
            "feeding_schedule.create", true,
            "vaccination_schedule.create", true,
            "work_task.create", true,
            "sale_plan.create", true,
            "cattle_movement.create", true,
            "feeding_log.create", true,
            "care_record.create", true,
            "vaccination_record.create", true,
            "growth_record.create", true);
    private static final Set<String> MEMBER_TOOLS = OWNER_ONLY.entrySet().stream()
            .filter(entry -> !entry.getValue()).map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());

    private AgentProposalToolRoles() { }

    static boolean ownerOnly(String tool) {
        Boolean owner = tool == null ? null : OWNER_ONLY.get(tool);
        if (owner == null) throw new AppException(ErrorCode.INVALID_INPUT, "Unknown action tool");
        return owner;
    }

    static boolean delegatedForbidden(String tool) {
        return "growth_record.create".equals(tool) || "cattle_movement.create".equals(tool);
    }

    static Set<String> toolsFor(boolean owner) {
        return owner ? OWNER_ONLY.keySet() : MEMBER_TOOLS;
    }
}
