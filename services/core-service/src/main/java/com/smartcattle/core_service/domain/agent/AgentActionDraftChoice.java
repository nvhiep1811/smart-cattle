package com.smartcattle.core_service.domain.agent;

public sealed interface AgentActionDraftChoice permits AgentActionDraftChoice.Propose, AgentActionDraftChoice.NoAction {
    record Propose(String cattleCode, String taskContent, String scheduledAt, String priority)
            implements AgentActionDraftChoice { }

    record NoAction(Reason reason, MissingField missingField) implements AgentActionDraftChoice { }

    enum Reason { MISSING_DETAILS, UNSUPPORTED }

    enum MissingField { CATTLE_CODE, SCHEDULED_AT, TASK_CONTENT, MULTIPLE }
}
