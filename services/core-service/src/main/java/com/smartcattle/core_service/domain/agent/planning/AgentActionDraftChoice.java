package com.smartcattle.core_service.domain.agent.planning;

import com.fasterxml.jackson.databind.JsonNode;

public sealed interface AgentActionDraftChoice permits AgentActionDraftChoice.Propose,
        AgentActionDraftChoice.ProposeTyped, AgentActionDraftChoice.NoAction {
    record Propose(String cattleCode, String taskContent, String scheduledAt, String priority, Integer durationMinutes)
            implements AgentActionDraftChoice {
        public Propose(String cattleCode, String taskContent, String scheduledAt, String priority) {
            this(cattleCode, taskContent, scheduledAt, priority, null);
        }
    }

    record ProposeTyped(String toolName, JsonNode candidate) implements AgentActionDraftChoice { }

    record NoAction(Reason reason, MissingField missingField) implements AgentActionDraftChoice { }

    enum Reason { MISSING_DETAILS, UNSUPPORTED }

    enum MissingField {
        CATTLE_CODE, SCHEDULED_AT, TASK_CONTENT, MULTIPLE, DURATION_MINUTES, BUSY_UNTIL, SCHEDULED_TIME,
        FEEDING_TARGET, FEED_TYPE, FEED_QUANTITY_UNIT, FEEDING_FREQUENCY
    }
}
