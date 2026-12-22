package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Only server-validated owner proposals can seed a revision. Never apply a partial parse. */
record WorkRevision(CreateRequest task, String question) {
    private static final String VERB = "(?:đổi|sửa|thay|chỉnh|dời|lùi|extend|change|update|set|move|edit)";
    private static final Pattern DUE_SHIFT = Pattern.compile(
            "(?iu)(?:(?:dời|lùi)\\s+hạn(?: chót)?\\s+"
                    + "|(?:(?:dời|lùi|doi|đổi|sửa|extend|move)\\s+)?(?:the\\s+)?(?:hạn(?: chót)?|han(?: chot)?|deadline|due)"
                    + "\\s*(?:thêm\\s+|them\\s+|by\\s+|\\+\\s*))"
                    + "(\\d{1,4})\\s*(?:phút|phut|minutes?|mins?)(?:\\s+thôi)?"
                    + "(?:\\s*,?\\s*(?:mấy cái kia|các mục khác|còn lại|các phần khác) giữ nguyên)?"
                    + "(?:\\s+(?:nha|nhé|please))?[.!]?");
    private static final String FIELD = "(?:người làm|người nhận|người thực hiện|giao cho|assignee|reassign|"
            + "công việc|tên việc|việc|title|task|(?:giờ )?bắt đầu|start(?: time)?|"
            + "(?:giờ )?kết thúc|xong|finish(?: time)?|end(?: time)?|hạn(?: chót)?|deadline|due(?: date)?|"
            + "làm trong|trong|thời lượng|duration|for)";
    private static final Pattern PART = Pattern.compile("(?iu)^(?:" + VERB + " )?(?:the )?(" + FIELD
            + ")(?:\\s*:\\s*|\\s+)(?:(?:sang|thành(?! viên)|là|lúc|to|at|by|for) )?(.+)$");
    private static final Pattern DIVIDER = Pattern.compile("(?iu)\\s*(?:[,;]|\\s+(?:và|and)\\s+(?=(?:"
            + VERB + " )?(?:the )?" + FIELD + "\\b))\\s*");
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Pattern CLOCK_REPLY = Pattern.compile(
            "(?iu)(?:lúc |at |by )?\\d{1,2}:\\d{2}(?:\\s*(?:am|pm))?(?:\\s+(?:nhé|please))?[.!]?");

    boolean accepts(String text) {
        if (text != null) text = command(text);
        return text != null && !text.contains("?") && (text.matches("(?iu)^(?:" + VERB + "|reassign)\\s+.+")
                || DUE_SHIFT.matcher(text).matches()
                || PART.matcher(text).matches() && !WorkDraftChecks.isAssignment(text)
                || "deadline-early".equals(question) && CLOCK_REPLY.matcher(text).matches());
    }

    private static String command(String text) {
        return text.strip().replaceFirst("(?iu)^(?:à|actually|vậy|then|khoan),?\\s+", "");
    }

    WorkRevision apply(String edit, LocalDateTime now, Function<String, UUID> member) {
        var title = task.title();
        var id = task.assignedMembershipId();
        var start = task.scheduledAt();
        var end = task.busyUntil();
        var due = task.dueAt();
        Integer duration = null;
        var seen = new HashSet<String>();
        var invalid = new WorkRevision(task, "edit");
        String normalized = command(edit);
        var shift = DUE_SHIFT.matcher(normalized);
        if (shift.matches()) {
            int delta = Integer.parseInt(shift.group(1));
            if (delta < 1 || delta > 1440) return invalid;
            normalized = "deadline " + ISO.format(task.dueAt().plusMinutes(delta));
        }
        if ("deadline-early".equals(question) && CLOCK_REPLY.matcher(normalized).matches()) {
            normalized = "deadline " + normalized;
        }
        for (String part : DIVIDER.split(normalized, -1)) {
            var match = PART.matcher(part);
            if (!match.matches()) return invalid;
            String key = match.group(1).toLowerCase(Locale.ROOT);
            String value = match.group(2).strip();
            if (key.matches("người .*|giao cho|assignee|reassign")) {
                if (!seen.add("person")) return invalid;
                id = member.apply(value);
                if (id == null) return new WorkRevision(task, "assignee");
            } else if (key.matches("công việc|tên việc|việc|title|task")) {
                if (!seen.add("title") || value.isEmpty() || value.length() > 150) return invalid;
                title = value;
            } else if (key.matches("làm trong|trong|thời lượng|duration|for")) {
                if (!seen.add("finish") || !value.matches("(?iu)\\d{1,4} *(?:phút|minutes?|mins?)")) return invalid;
                duration = WorkDraftChecks.minutes("for " + value);
                if (duration == null || duration < 1 || duration > 1440) return invalid;
            } else {
                if (value.matches("(?iu)(?:thêm|them|by|\\+).*")) return invalid;
                var parsed = AgentRelativeTimeParser.parse(value, now);
                if (parsed.ambiguous() || parsed.contradiction() || parsed.times().size() != 1
                        || parsed.dates().size() > 1) return invalid;
                String slot = key.matches(".*bắt đầu|start.*") ? "start"
                        : key.matches("hạn.*|deadline|due.*") ? "due" : "finish";
                if (!seen.add(slot)) return invalid;
                var original = switch (slot) { case "start" -> start; case "due" -> due; default -> end; };
                var date = parsed.dates().isEmpty() ? original.toLocalDate() : parsed.dates().getFirst().date();
                var at = date.atTime(parsed.times().getFirst().time());
                switch (slot) {
                    case "start" -> start = at;
                    case "due" -> due = at;
                    default -> end = at;
                }
            }
        }
        if (duration != null) end = start.plusMinutes(duration);
        String problem = !start.isAfter(now) ? "past" : !end.isAfter(start) ? "conflict"
                : due.isBefore(end) ? "deadline-early" : null;
        if ("deadline-early".equals(problem)) {
            // Only the working copy carries the user's explicit changes. Never adopt the invalid deadline.
            return new WorkRevision(new CreateRequest(title, task.description(), start, task.dueAt(),
                    task.priority(), id, end), problem);
        }
        if (problem != null) return new WorkRevision(task, problem);
        return new WorkRevision(new CreateRequest(title, task.description(), start, due, task.priority(), id, end), null);
    }

    String evidence() {
        return "Giao việc " + task.title() + " cho thành viên " + task.assignedMembershipId()
                + ", bắt đầu " + ISO.format(task.scheduledAt()) + ", bận đến " + ISO.format(task.busyUntil())
                + ", hạn " + ISO.format(task.dueAt()) + ", " + task.priority() + " priority"
                + (task.description() == null ? "" : ", " + task.description());
    }
}
