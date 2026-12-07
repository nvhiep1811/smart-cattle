package com.smartcattle.core_service.domain.agent.dialogue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;

/**
 * The model sometimes applies a relative offset ("ngày mai", "hôm qua") to the already resolved server date and
 * returns a day that the user never said. When the user's own text grounds exactly one date and the model's clock
 * time is one the user said, the date is replaced with the grounded one. The source policy still validates the
 * result unchanged, so direction rules (past records, future schedules) keep rejecting wrong requests.
 */
final class AgentDraftDateSnap {
    private static final List<String> DATE_TIME_FIELDS = List.of("scheduledAt", "busyUntil", "dueAt", "measuredAt", "movedAt");

    private AgentDraftDateSnap() { }

    static AgentActionDraftChoice apply(AgentActionDraftChoice choice, AgentDraftContext context) {
        if (context == null) return choice;
        try {
            if (choice instanceof AgentActionDraftChoice.ProposeTyped typed) return snapTyped(typed, context);
            if (choice instanceof AgentActionDraftChoice.Propose care) return snapCare(care, context);
        } catch (DateTimeException | IllegalArgumentException unparsable) {
            // Leave the model value alone; the source policy rejects it exactly as before.
        }
        return choice;
    }

    private static AgentActionDraftChoice snapCare(AgentActionDraftChoice.Propose care, AgentDraftContext context) {
        if (care.scheduledAt() == null) return care;
        Grounded grounded = Grounded.of(context.resolveTemporalTimeline());
        if (grounded == null) return care;
        LocalDateTime model = LocalDateTime.parse(care.scheduledAt());
        if (model.toLocalDate().equals(grounded.date)) return care;
        if (!grounded.times.contains(model.toLocalTime())) return care;
        return new AgentActionDraftChoice.Propose(care.cattleCode(), care.taskContent(),
                LocalDateTime.of(grounded.date, model.toLocalTime()).toString(), care.priority(), care.durationMinutes());
    }

    private static AgentActionDraftChoice snapTyped(AgentActionDraftChoice.ProposeTyped typed, AgentDraftContext context) {
        if (!(typed.candidate() instanceof ObjectNode original)) return typed;
        boolean work = "work_task.create".equals(typed.toolName());
        Grounded grounded = Grounded.of(work ? context.resolveWorkTemporalTimeline() : context.resolveTemporalTimeline());
        if (grounded == null) return typed;
        ObjectNode copy = original.deepCopy();
        boolean changed = false;
        for (String field : DATE_TIME_FIELDS) {
            JsonNode value = copy.get(field);
            if (value == null || !value.isTextual()) continue;
            LocalDateTime model = LocalDateTime.parse(value.asText());
            if (model.toLocalDate().equals(grounded.date)) continue;
            // All fields must be repairable, otherwise nothing changes (a work task keeps its three times consistent).
            if (!grounded.times.contains(model.toLocalTime())) return typed;
            copy.put(field, LocalDateTime.of(grounded.date, model.toLocalTime()).toString());
            changed = true;
        }
        // Only a single occurrence has start == end; a daily schedule's bounded end date must come from the user.
        if ("feeding_schedule.create".equals(typed.toolName()) && "ONCE".equals(text(copy, "frequency"))) {
            for (String field : List.of("startDate", "endDate")) {
                String value = text(copy, field);
                if (value != null && !LocalDate.parse(value).equals(grounded.date)) {
                    copy.put(field, grounded.date.toString());
                    changed = true;
                }
            }
        }
        return changed ? new AgentActionDraftChoice.ProposeTyped(typed.toolName(), copy) : typed;
    }

    private static String text(ObjectNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private record Grounded(LocalDate date, Set<LocalTime> times) {
        static Grounded of(AgentDraftContext.ResolvedTimeline timeline) {
            if (timeline.ambiguousOrContradictory()) return null;
            Set<LocalDate> dates = timeline.distinctDates();
            if (dates.size() != 1) return null;
            return new Grounded(dates.iterator().next(), timeline.distinctTimes());
        }
    }
}
