package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.farm.api.FarmAssigneeLookup.Candidate;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Only server-validated owner proposals can seed a revision. Never apply a partial parse. */
record WorkRevision(CreateRequest task, String question) {
    private static final String VERB = "(?:đổi|sửa|thay|chỉnh|dời|lùi|extend|change|update|set|move|edit)";
    // Keep the original name for the tenant-scoped lookup.
    private static final Pattern SAME_WORKER = Pattern.compile(
            "(?iu)^(?:vẫn|van)\\s+(@?[\\p{L}\\p{M}\\d .'-]+?)\\s*[,;]\\s*(.+)$");
    private static final String DUE_PREFIX =
            "(?:chi )?(?:(?:cho|gia|doi|lui|sua|chinh|extend|move) )?(?:the )?(?:han(?: chot| hoan thanh)?|deadline|due)";
    private static final String END = "(?: (?:nua|thoi))?"
            + "(?:(?: nhe)?,? giu nguyen (?:gio lam|ban nhap(?: vua tao)?|(?:cac )?thong tin con lai))?"
            + "(?:,? (?:may cai kia|(?:cac )?(?:thong tin|muc|phan|truong) (?:khac|con lai)|con lai) giu nguyen)?"
            + "(?: (?:giup|cho) (?:minh|toi|em))?(?: (?:nha|nhe|please))?[.!]?";
    private static final Pattern DUE_SHIFT = Pattern.compile(
            "(?:(?:doi|lui) han(?: chot)? |" + DUE_PREFIX + " *(?:them |by |\\+ *))"
                    + "(\\d{1,4}) *(?:phut|minutes?|mins?)" + END);
    private static final String CLOCK = "\\d{1,2}:\\d{2}(?::\\d{2})?";
    private static final String SPOKEN_CLOCK = "\\d{1,2} *(?:gio|h|g)(?: *\\d{1,2}(?: *phut)?)?";
    private static final String LOCAL_CLOCK = "(?:" + CLOCK + "|" + SPOKEN_CLOCK + ")(?: (?:sang|trua|chieu|toi|dem))?";
    private static final Pattern DUE_TIME = Pattern.compile(
            DUE_PREFIX + "(?: *: *| )(?:(?:sang|thanh|la|luc|to|at) )?(" + LOCAL_CLOCK + ")"
                    + "(?: (?:ngay )?(\\d{1,2}/\\d{1,2}(?:/\\d{4})?))?" + END);
    private static final Pattern DUE_ATTEMPT = Pattern.compile(
            "^" + DUE_PREFIX + "(?: *(?:them |by |\\+)| (?:thanh|sang|la|luc) \\d)");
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
            "(?:luc |at |by )?(" + CLOCK + " *(?:am|pm)|" + LOCAL_CLOCK + ")(?: (?:nhe|please))?[.!]?");

    boolean accepts(String text) {
        if (text != null) text = command(text);
        if (text == null || text.contains("?")) return false;
        var worker = SAME_WORKER.matcher(text);
        var folded = foldDeadline(worker.matches() ? worker.group(2) : text);
        return text.matches("(?iu)^(?:" + VERB + "|reassign)\\s+.+")
                || DUE_SHIFT.matcher(folded).matches() || DUE_TIME.matcher(folded).matches()
                || DUE_ATTEMPT.matcher(folded).find()
                || PART.matcher(text).matches() && !WorkDraftChecks.isAssignment(text)
                || "deadline-early".equals(question) && CLOCK_REPLY.matcher(folded).matches();
    }

    private static String foldDeadline(String text) {
        return fold(AgentInputNormalizer.normalize(text)).replaceFirst("^(?:a|thoi),? ", "");
    }

    // Only normalize an entire matched clock. The shared parser still validates the time and date.
    private static String deadlineClock(String clock) {
        return clock.replace("gio", "giờ").replace("phut", "phút")
                .replace("sang", "sáng").replace("trua", "trưa").replace("chieu", "chiều")
                .replace("toi", "tối").replace("dem", "đêm");
    }

    // A missing date can inherit the draft day; an unread date or clock fragment cannot.
    private static boolean fullyParsed(String value, AgentRelativeTimeParser.ParsedTurnTime parsed) {
        var remainder = new StringBuilder(value);
        var time = parsed.times().getFirst();
        // A combined date/time mention may give both fields the same span.
        remainder.replace(time.start(), time.end(), " ".repeat(time.end() - time.start()));
        for (var date : parsed.dates()) {
            remainder.replace(date.start(), date.end(), " ".repeat(date.end() - date.start()));
        }
        String rest = fold(remainder.toString()).strip();
        return rest.matches("(?:(?:luc|at) )?(?:nhe|please)?[.!]?")
                || !parsed.dates().isEmpty() && rest.matches("(?:(?:ngay|on|at|luc) ?)*(?:nhe|please)?[.!]?");
    }

    private static String fold(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("\\s+", " ");
    }

    private boolean sameWorker(String name, Candidate candidate) {
        if (candidate == null || !task.assignedMembershipId().equals(candidate.membershipId())) return false;
        // The directory searches by substring; a single result may still be a different name.
        String reference = fold(name).replaceFirst("^@", "");
        return reference.equals("thanh vien " + candidate.membershipId())
                || candidate.label() != null && reference.equals(fold(candidate.label()));
    }

    private static String command(String text) {
        return text.strip().replaceFirst("(?iu)^(?:à|actually|vậy|vay|then|khoan),?\\s+", "");
    }

    WorkRevision apply(String edit, LocalDateTime now, Function<String, Candidate> member) {
        var title = task.title();
        var id = task.assignedMembershipId();
        var start = task.scheduledAt();
        var end = task.busyUntil();
        var due = task.dueAt();
        Integer duration = null;
        var seen = new HashSet<String>();
        var invalid = new WorkRevision(task, "edit");
        String normalized = command(edit);
        var worker = SAME_WORKER.matcher(normalized);
        boolean repeated = worker.matches();
        var folded = foldDeadline(repeated ? worker.group(2) : normalized);
        var shift = DUE_SHIFT.matcher(folded);
        var absolute = DUE_TIME.matcher(folded);
        var reply = CLOCK_REPLY.matcher(folded);
        // “Vẫn …” asserts the existing assignee. It is never a request to reassign.
        if (repeated && !sameWorker(worker.group(1), member.apply(worker.group(1)))) return invalid;
        if (shift.matches()) {
            int delta = Integer.parseInt(shift.group(1));
            if (delta < 1 || delta > 1440) return invalid;
            normalized = "deadline " + ISO.format(task.dueAt().plusMinutes(delta));
        } else if (absolute.matches()) {
            normalized = "deadline " + deadlineClock(absolute.group(1))
                    + (absolute.group(2) == null ? "" : " ngày " + absolute.group(2));
        } else if ("deadline-early".equals(question) && reply.matches()) {
            normalized = "deadline " + deadlineClock(reply.group(1));
        } else if (repeated) {
            return invalid;
        }
        for (String part : DIVIDER.split(normalized, -1)) {
            var match = PART.matcher(part);
            if (!match.matches()) return invalid;
            String key = match.group(1).toLowerCase(Locale.ROOT);
            String value = match.group(2).strip();
            if (key.matches("người .*|giao cho|assignee|reassign")) {
                if (!seen.add("person")) return invalid;
                var assignee = member.apply(value);
                if (assignee == null) return new WorkRevision(task, "assignee");
                id = assignee.membershipId();
            } else if (key.matches("công việc|tên việc|việc|title|task")) {
                if (!seen.add("title") || value.isEmpty() || value.length() > 150) return invalid;
                title = value;
            } else if (key.matches("làm trong|trong|thời lượng|duration|for")) {
                if (!seen.add("finish") || !value.matches("(?iu)\\d{1,4} *(?:phút|minutes?|mins?)")) return invalid;
                duration = WorkDraftChecks.minutes("for " + value);
                if (duration == null || duration < 1 || duration > 1440) return invalid;
            } else {
                if (value.matches("(?iu)(?:thêm|them|by|\\+).*")) return invalid;
                value = AgentInputNormalizer.normalize(value);
                var parsed = AgentRelativeTimeParser.parse(value, now);
                if (parsed.ambiguous() || parsed.contradiction() || parsed.times().size() != 1
                        || parsed.dates().size() > 1 || !fullyParsed(value, parsed)) return invalid;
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
