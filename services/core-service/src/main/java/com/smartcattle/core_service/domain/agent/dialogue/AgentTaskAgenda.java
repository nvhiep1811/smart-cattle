package com.smartcattle.core_service.domain.agent.dialogue;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

record AgentTaskAgenda(boolean today, boolean overdue, boolean priority, int limit) {
    private static final Pattern TODAY = Pattern.compile("\\b(?:hom nay|bua nay|hnay|today)\\b");
    private static final Pattern OVERDUE = Pattern.compile("\\b(?:qua han|tre han|overdue|past due)\\b");
    private static final Pattern PRIORITY = Pattern.compile("\\b(?:uu tien|priority|priorities)\\b");
    private static final Pattern TASK = Pattern.compile("\\b(?:viec|tasks?|jobs?)\\b");
    private static final Pattern LIMIT = Pattern.compile(
            "\\b(?:toi da |top |at most |limit )?(\\d{1,2}|mot|hai|ba|one|two|three) " +
            "(?:(?:cong |overdue |unfinished |open |priority )?(?:viec|tasks?|jobs?)\\b|thoi\\b)");
    private static final Pattern OTHER = Pattern.compile(
            "\\b(?:giao viec|tao viec|soan|sua|doi han|doi gio|ranh|ban tu|ai lam|ai co the|" +
            "da xong|da hoan thanh|da huy|khong qua han|chua qua han|ngay mai|hom qua|tomorrow|yesterday|" +
            "(?<!not )completed|cancelled|assign|create|reschedule|available|not overdue)\\b");
    private static final Pattern NARROWER_SCOPE = Pattern.compile(
            "@|\\b(?:cua|chuong|lo|nhan vien|nguoi lam|nguoi nhan|phu trach|barn|lot|assigned|worker|" +
            "cho (?!toi |minh |em |xem\\b|coi\\b)|for (?!today\\b)|sang nay|chieu nay|toi nay|" +
            "before|after|morning|afternoon|tonight|\\d{1,2}[:/]\\d{1,2})\\b");
    private static final Pattern REQUEST = Pattern.compile(
            "\\b(?:con viec|viec nao|chua xong|chua hoan thanh|cho (?:toi |minh )?(?:xem|coi)|" +
            "danh sach|liet ke|show|list|unfinished|not completed|open tasks)\\b");
    private static final Pattern SHORT_LOOKUP = Pattern.compile(
            "(?:(?:cong )?viec (?:hom nay|bua nay|hnay)|(?:hom nay|bua nay|hnay) (?:cong )?viec|" +
            "today(?:'s)? tasks|tasks today)[?!. ]*");

    static boolean hasScope(String prompt) {
        String text = fold(prompt);
        return TODAY.matcher(text).find() || OVERDUE.matcher(text).find();
    }

    static AgentTaskAgenda parse(String prompt) {
        String text = fold(prompt);
        boolean today = TODAY.matcher(text).find();
        boolean overdue = OVERDUE.matcher(text).find();
        if ((!today && !overdue) || OTHER.matcher(text).find() || NARROWER_SCOPE.matcher(text).find()) return null;
        var count = LIMIT.matcher(text);
        int limit = !count.find() ? 3 : switch (count.group(1)) {
            case "mot", "one" -> 1;
            case "hai", "two" -> 2;
            case "ba", "three" -> 3;
            default -> Math.clamp(Integer.parseInt(count.group(1)), 1, 10);
        };
        return new AgentTaskAgenda(today, overdue, PRIORITY.matcher(text).find(), limit);
    }

    static boolean explicitLookup(String prompt) {
        String text = fold(prompt);
        var agenda = parse(prompt);
        return agenda != null && TASK.matcher(text).find()
                && (REQUEST.matcher(text).find() || SHORT_LOOKUP.matcher(text).matches() || agenda.overdue());
    }

    private static String fold(String prompt) {
        return Normalizer.normalize(prompt.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("\\s+", " ");
    }
}
