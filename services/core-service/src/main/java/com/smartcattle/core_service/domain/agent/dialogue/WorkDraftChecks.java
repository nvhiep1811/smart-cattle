package com.smartcattle.core_service.domain.agent.dialogue;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** Interpret only user-supplied work details. Never resolve membership outside the captured farm. */
final class WorkDraftChecks {
    private static final Pattern ASSIGN = Pattern.compile(
            "(?iu)^(?:(?:hãy|nhờ bạn|giúp tôi|vui lòng|làm ơn|please)\\s+)?"
                    + "(?:giao|phân công|tạo (?:công )?việc|assign|(?:(?:ngày )?mai )?nhờ(?= (?:thành viên|@|anh |chị |em )))\\s+");
    private static final Pattern MEMBER = Pattern.compile("(?i)\\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\b");
    private static final Pattern LENGTH = Pattern.compile(
            "(?iu)(?:\\b(?:mất|trong|làm|kéo dài|for|duration|lasts?)\\s+|(?<=\\d{1,2}:\\d{2}|giờ \\d{2}|chiều|sáng|tối),\\s*)"
                    + "(\\d{1,4})\\s*(?:phút|minutes?|mins?)\\b");
    private static final Pattern DUE = Pattern.compile("(?iu)\\b(?:hạn|chậm nhất|deadline|due)\\b");

    private WorkDraftChecks() {}

    private static final Pattern OFFSET = Pattern.compile(
            "(?iu)^(?:(?:hạn(?: chót)?|deadline|due)\\s+)?(?:sau\\s+|in\\s+)?(\\d{1,4})\\s*(?:phút|minutes?|mins?)"
                    + "(?:\\s+(?:tính từ|kể từ|từ|from|after)\\s+(?:lúc |khi |the )?(bắt đầu|start|kết thúc|xong|finish|end))?[.!]?$");
    private static final Pattern SAME_FINISH = Pattern.compile(
            "(?iu)^(?:hạn )?(?:bằng (?:giờ |lúc )?(?:kết thúc|xong)|same as (?:the )?(?:finish|end)(?: time)?)[.!]?$");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

    static String deadlineReply(AgentDraftContext prior, String reply) {
        var timeline = prior.resolveWorkTemporalTimeline();
        var times = timeline.resolvedDateTimes();
        if (timeline.ambiguousOrContradictory() || times.isEmpty() || times.size() > 2
                || timeline.distinctDates().size() != 1
                || timeline.times().stream().anyMatch(t -> DUE.matcher(t.prefixWindow()).find())) return reply;
        var start = times.getFirst();
        Integer length = minutes(prior.combinedEvidenceText());
        var finish = length != null && length > 0 && length <= 1440 ? start.plusMinutes(length)
                : times.size() == 2 && timeline.isGroundedFinish(times.getLast()) ? times.getLast() : null;
        if (finish == null || !finish.isAfter(start) || !finish.toLocalDate().equals(start.toLocalDate())) return reply;
        String text = AgentInputNormalizer.normalize(reply).strip();
        if (SAME_FINISH.matcher(text).matches()) return "deadline " + finish.format(CLOCK);
        var offset = OFFSET.matcher(text);
        if (offset.matches() && offset.group(2) != null) {
            var base = offset.group(2).matches("(?iu)bắt đầu|start") ? start : finish;
            var due = base.plusMinutes(Integer.parseInt(offset.group(1)));
            if (due.toLocalDate().equals(start.toLocalDate())) return "deadline " + due.format(CLOCK);
        }
        if (text.matches("(?iu)(?:at |lúc |by )?\\d{1,2}(?::\\d\\d|\\s*(?:giờ|h)\\s*\\d{0,2})(?:\\s*[ap]m)?[.!]?"))
            return "deadline " + text.replaceFirst("(?iu)^(at|lúc|by) ", "");
        return reply;
    }

    record Question(String key, Object... args) {}

    static Question deadlineProblem(AgentDraftContext context) {
        if (context == null || context.activeTurns().stream().noneMatch(t -> isAssignment(t.text()))) return null;
        var question = nextQuestion(context, true);
        return question != null && question.key().startsWith("deadline-") ? question : null;
    }

    static Question nextQuestion(AgentDraftContext context, boolean work) {
        if (context == null || !context.owner() || context.delegated()) return null;
        if (work) {
            var ids = explicitIds(context);
            int matches = ids.isEmpty() ? context.assigneeCandidates().size() : ids.size();
            if (matches == 0) return new Question("assignee");
            if (matches > 1) return new Question("namesakes");
        }
        var timeline = work ? context.resolveWorkTemporalTimeline() : context.resolveTemporalTimeline();
        var clocks = timeline.times();
        var times = timeline.resolvedDateTimes();
        if (timeline.ambiguousOrContradictory() || clocks.size() > (work ? 3 : 1)) return new Question("conflict");
        if (clocks.isEmpty()) return work && timeline.distinctDates().size() == 1 ? new Question("start") : null;
        if (timeline.distinctDates().isEmpty()) return new Question(work ? "date" : "care-date");
        if (times.isEmpty()) return new Question("conflict");
        if (work && DUE.matcher(clocks.getFirst().prefixWindow()).find()) return null;
        var start = times.getFirst();
        if (!start.isAfter(context.anchorNow())) return new Question("past");
        if (!work) return null;
        Integer minutes = minutes(context.combinedEvidenceText());
        if (minutes != null && (minutes < 1 || minutes > 1440)) return new Question("duration");
        if (times.size() == 1 && minutes == null) return new Question("finish");
        boolean hasDue = clocks.stream().skip(1).anyMatch(t -> DUE.matcher(t.prefixWindow()).find());
        if (times.size() > 1 && !times.get(1).isAfter(start)) return new Question("conflict");
        if (hasDue && times.size() == 3 && timeline.isGroundedFinish(times.get(1))
                && DUE.matcher(clocks.getLast().prefixWindow()).find() && times.getLast().isBefore(times.get(1)))
            return new Question("deadline-early", times.get(1).format(CLOCK));
        if (minutes != null && hasDue && times.get(1).isBefore(start.plusMinutes(minutes))) return new Question("conflict");
        if (!hasDue) {
            var finish = minutes == null ? times.get(1) : start.plusMinutes(minutes);
            if (times.size() > 2 || times.size() == 2 && (!times.get(1).equals(finish)
                    || !timeline.isGroundedFinish(finish))) return new Question("conflict");
            var offset = OFFSET.matcher(context.currentText().strip());
            if (offset.matches()) {
                int delta = Integer.parseInt(offset.group(1));
                var fromStart = start.plusMinutes(delta);
                var fromFinish = finish.plusMinutes(delta);
                if (delta > 0 && fromFinish.toLocalDate().equals(start.toLocalDate()) && offset.group(2) == null) {
                    if (fromStart.isBefore(finish)) return new Question("deadline-early", finish.format(CLOCK));
                    return new Question("deadline-anchor", fromStart.format(CLOCK), fromFinish.format(CLOCK));
                }
                return new Question("deadline-full");
            }
            return new Question("deadline", finish.format(DateTimeFormatter.ofPattern("HH:mm, dd/MM/yyyy")));
        }
        return null;
    }

    static boolean isAssignment(String text) {
        return text != null && ASSIGN.matcher(text.strip()).find();
    }

    private static List<UUID> explicitIds(AgentDraftContext context) {
        return MEMBER.matcher(context.combinedEvidenceText()).results()
                .map(m -> UUID.fromString(m.group())).distinct().toList();
    }

    static boolean matchesAssignee(AgentDraftContext context, String assigned) {
        UUID id = UUID.fromString(assigned);
        var explicit = explicitIds(context);
        if (!explicit.isEmpty()) return explicit.size() == 1 && id.equals(explicit.getFirst());
        var candidates = context.assigneeCandidates();
        return candidates.size() == 1 && id.equals(candidates.getFirst().membershipId());
    }

    static Integer minutes(String text) {
        var length = LENGTH.matcher(text);
        return length.find() ? Integer.valueOf(length.group(1)) : null;
    }

    static boolean explicitDeadline(AgentDraftContext.ResolvedTimeline timeline, LocalDateTime due) {
        var times = timeline.resolvedDateTimes();
        for (int i = 0; i < times.size(); i++) {
            if (due.equals(times.get(i)) && DUE.matcher(timeline.times().get(i).prefixWindow()).find()) {
                return true;
            }
        }
        return false;
    }

    static boolean matchesDuration(AgentDraftContext.ResolvedTimeline timeline, LocalDateTime start,
                                   LocalDateTime due, LocalDateTime finish, int minutes) {
        var times = timeline.resolvedDateTimes();
        if (times.size() < 2 || times.size() > 3 || !times.getFirst().equals(start)
                || !finish.equals(start.plusMinutes(minutes)) || due.isBefore(finish)) return false;
        boolean deadline = false;
        for (int i = 1; i < times.size(); i++) {
            var clock = timeline.times().get(i);
            if (DUE.matcher(clock.prefixWindow()).find() && times.get(i).equals(due)) deadline = true;
            else if (!times.get(i).equals(finish) || !timeline.isGroundedFinish(finish)) return false;
        }
        return deadline;
    }
}
