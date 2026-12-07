package com.smartcattle.core_service.domain.agent.planning;

import java.util.List;

/**
 * Bounded, authority-free, PII-free prompt context passed from dialogue into action-draft planning.
 * Never carries account emails or raw user IDs.
 */
public record AgentDraftPromptContext(
        List<String> priorUserTurns,
        List<String> resolvedDateHints,
        List<EntityHint> entityHints,
        boolean continuingOpenDraft) {

    public AgentDraftPromptContext {
        priorUserTurns = priorUserTurns == null ? List.of() : List.copyOf(priorUserTurns);
        resolvedDateHints = resolvedDateHints == null ? List.of() : List.copyOf(resolvedDateHints);
        entityHints = entityHints == null ? List.of() : List.copyOf(entityHints);
    }

    public static AgentDraftPromptContext empty() {
        return new AgentDraftPromptContext(List.of(), List.of(), List.of(), false);
    }

    public boolean isEmpty() {
        return priorUserTurns.isEmpty() && resolvedDateHints.isEmpty() && entityHints.isEmpty();
    }

    public record EntityHint(String kind, String label, String id) { }
}
