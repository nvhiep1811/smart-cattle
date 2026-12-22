package com.smartcattle.core_service.domain.agent.dialogue;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic VI/EN relative date and clock-time parser anchored to a captured OperationsClock time.
 * Only infer a missing year for day/month expressions with calendar or clock context.
 */
final class AgentRelativeTimeParser {
    private static final Pattern ISO_DT = Pattern.compile(
            "(?<![0-9])([0-9]{4}[-/][0-9]{1,2}[-/][0-9]{1,2})[ T]([0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?)(?![0-9:.+Z-])");
    private static final Pattern VN_DT = Pattern.compile(
            "(?<![0-9/.-])([0-9]{1,2}[-/.][0-9]{1,2}[-/.][0-9]{4})\\s+(?:lúc\\s+)?([0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?)(?![0-9:+Z-]|\\.[0-9])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ISO_DATE = Pattern.compile(
            "(?<![A-Za-z0-9])([0-9]{4}[-/][0-9]{1,2}[-/][0-9]{1,2})(?![A-Za-z0-9])");
    private static final Pattern VN_DATE = Pattern.compile(
            "(?<![0-9/.-])([0-9]{1,2}[-/.][0-9]{1,2}[-/.][0-9]{4})(?![0-9/]|[.-][0-9])");
    private static final Pattern LONG_VN_DATE = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}_])(?:ngày\\s+)?([0-9]{1,2})\\s+tháng\\s+([0-9]{1,2})\\s+năm\\s+([0-9]{4})(?![0-9])");
    // Explicit calendar markers work even if the clock arrives in another turn.
    private static final Pattern SHORT_DATE = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}_])(?:ngày|on(?=\\s+\\d{1,2}/\\d{1,2}[.!]?\\s*$))\\s+"
                    + "(\\d{1,2})\\s*(?:/\\s*|\\s+tháng\\s+)(\\d{1,2})(?![0-9/])(?!\\s+năm\\s+\\d{4})(?!\\s*/)");
    private static final Pattern ZONED_CLOCK = Pattern.compile(
            "(?iu)\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s*(?:UTC|GMT|Z)\\b|[+-]\\d{2}:?\\d{2}\\b)");
    private static final Pattern BEFORE_CLOCK = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}_/.-])(\\d{1,2})\\s*/\\s*(\\d{1,2})(?:\\s*,\\s*|\\s+)"
                    + "(?:(?:lúc|từ|bắt\\s+đầu(?:\\s+lúc)?|at|from|starting(?:\\s+at)?)\\s+)?");
    private static final Pattern RELATIVE_DAY = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])("
                    + "the\\s+day\\s+after\\s+tomorrow|day\\s+after\\s+tomorrow|"
                    + "the\\s+day\\s+before\\s+yesterday|day\\s+before\\s+yesterday|"
                    + "tomorrow\\s+(?:morning|afternoon|evening|night)|"
                    + "yesterday\\s+(?:morning|afternoon|evening)|"
                    + "this\\s+(?:morning|afternoon|evening)|tonight|last\\s+night|"
                    + "today|tomorrow|yesterday|"
                    + "ngày\\s+hôm\\s+nay|ngày\\s+hôm\\s+qua|ngày\\s+hôm\\s+kia|ngày\\s+mai|ngày\\s+mốt|ngày\\s+kia|"
                    + "(?:sáng|trưa|chiều|tối|đêm)\\s+hôm\\s+(?:nay|qua)|"
                    + "(?:sáng|trưa|chiều|tối|đêm)\\s+(?:nay|mai|qua)|"
                    + "hôm\\s+nay|bữa\\s+nay|hôm\\s+qua|hôm\\s+kia|mai|mốt"
                    + ")(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CLOCK_SUFFIX = Pattern.compile("(?iu)\\s*(?:am|pm|sáng|trưa|chiều|tối|đêm)(?![\\p{L}\\p{N}_])");
    private static final Pattern CLOCK_COLON = Pattern.compile(
            "(?<![0-9:-])([01]?[0-9]|2[0-3]):([0-5][0-9])(?::([0-5][0-9]))?(?!:[0-9])\\s*(am|pm|sáng|trưa|chiều|tối|đêm)?(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CLOCK_VN_HOUR = Pattern.compile(
            "(?<![\\p{L}\\p{N}_-])(\\d{1,2})\\s*(?:h|g|giờ)\\s*(?:(\\d{1,2})(?:\\s*phút)?)?\\s*(sáng|trưa|chiều|tối|đêm)?(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CLOCK_EN_MERIDIEM = Pattern.compile(
            "(?<![0-9.])(1[0-2]|0?[1-9])(?::([0-5][0-9]))?\\s*(am|pm)(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DURATION_PREFIX = Pattern.compile(
            "(?iu)(?:trong|mất|khoảng|kéo\\s+dài|for|duration|lasts?)\\s*$");
    private static final Pattern AMBIGUOUS_TEMPORAL = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])("
                    + "tuần\\s+(?:sau|tới|này|trước)|tháng\\s+(?:sau|tới|này|trước)|năm\\s+(?:sau|tới)|"
                    + "cuối\\s+tuần|vài\\s+ngày(?:\\s+nữa)?|hôm\\s+nào|bữa\\s+nào|lát\\s+nữa|t[iíy]\\s+nữa|sau\\s+này|"
                    + "(?:thứ\\s+(?:hai|ba|tư|năm|sáu|bảy|2|3|4|5|6|7)|chủ\\s+nhật)(?:\\s+(?:tuần\\s+)?(?:tới|sau|này))?|"
                    + "next\\s+(?:week|month|year|weekend|monday|tuesday|wednesday|thursday|friday|saturday|sunday)|"
                    + "this\\s+(?:week|month|weekend)|last\\s+(?:week|month)|in\\s+a\\s+few\\s+days|"
                    + "(?:later|soon|sometime)|"
                    + "(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)"
                    + ")(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PARTIAL_DATE = Pattern.compile("(?<![0-9/])\\d{1,2}/\\d{1,2}(?![0-9/])");
    private static final Pattern PARTIAL_VN_DAY_MONTH = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}_])ngày\\s+\\d{1,2}(?:\\s+tháng\\s+\\d{1,2})?(?![0-9/])(?!\\s+năm\\s+\\d{4})(?!\\s+tháng\\s+\\d{1,2}\\s+năm\\s+\\d{4})(?!\\s*/)(?![-.][0-9])");
    private static final Pattern DAY_PART_WORD = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])(sáng|trưa|chiều|tối|đêm|morning|afternoon|evening|night|tonight)(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern EXPLICIT_FINISH = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])(?:bận\\s+đến|(?:dự\\s+kiến\\s+)?(?:kết\\s+thúc|hoàn\\s+tất|xong)(?:\\s+dự\\s+kiến)?|(?:planned|expected)\\s+(?:end|finish)|finish(?:es)?|end(?:s)?|busy\\s*until)\\s*(?:lúc|at|ngày|on|là|thành)?\\s*[:=]?\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern RANGE_FINISH = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])(?:đến|until|to)\\s*(?:lúc|at)?\\s*[:=]?\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DEADLINE_LABEL = Pattern.compile("hạn|deadline|due", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private AgentRelativeTimeParser() { }

    record ParsedTurnTime(
            LocalDate anchorDate,
            List<DateMention> dates,
            List<TimeMention> times,
            List<DateTimeMention> dateTimes,
            Set<String> dayParts,
            boolean ambiguous,
            boolean contradiction) {
        boolean hasAnyDate() { return !dates.isEmpty() || !dateTimes.isEmpty(); }
        boolean hasAnyTime() { return !times.isEmpty() || !dateTimes.isEmpty(); }
    }

    record DateMention(LocalDate date, int start, int end, boolean explicit, String dayPart, String raw) { }
    record TimeMention(LocalTime time, int start, int end, boolean hasSeconds, String dayPart, boolean finishCue,
                       boolean rangeCue, String prefixWindow, String raw) { }
    record DateTimeMention(LocalDateTime dateTime, int start, int end, boolean explicit, boolean finishCue, boolean rangeCue, String prefixWindow) { }

    static String stripDateTimeMentions(String text, LocalDateTime anchorNow) {
        if (text == null || text.isBlank()) return "";
        ParsedTurnTime parsed = parse(text, anchorNow);
        char[] chars = text.toCharArray();
        for (DateTimeMention dt : parsed.dateTimes()) blankRange(chars, dt.start(), dt.end());
        for (DateMention d : parsed.dates()) blankRange(chars, d.start(), d.end());
        for (TimeMention t : parsed.times()) blankRange(chars, t.start(), t.end());
        return new String(chars);
    }

    private static void blankRange(char[] chars, int start, int end) {
        int hi = Math.min(chars.length, end);
        for (int i = Math.max(0, start); i < hi; i++) {
            chars[i] = ' ';
        }
    }

    static ParsedTurnTime parse(String text, LocalDateTime anchorNow) {
        LocalDate anchorDate = anchorNow == null ? LocalDate.now() : anchorNow.toLocalDate();
        if (text == null || text.isBlank()) {
            return new ParsedTurnTime(anchorDate, List.of(), List.of(), List.of(), Set.of(), false, false);
        }
        // Drafts use farm-local wall time. Neither a UTC stamp nor its offset is a second business clock.
        if (ZONED_CLOCK.matcher(text).find()) {
            return new ParsedTurnTime(anchorDate, List.of(), List.of(), List.of(), Set.of(), true, false);
        }
        List<int[]> claimed = new ArrayList<>();
        List<DateTimeMention> dateTimes = new ArrayList<>();
        List<DateMention> dates = new ArrayList<>();
        List<TimeMention> times = new ArrayList<>();
        Set<String> dayParts = new LinkedHashSet<>();
        StringBuilder masked = new StringBuilder(text);
        Matcher shortDate = SHORT_DATE.matcher(text);
        while (shortDate.find()) {
            LocalDate nearest = nearestDayMonth(Integer.parseInt(shortDate.group(1)), Integer.parseInt(shortDate.group(2)), anchorDate);
            if (nearest == null) continue;
            dates.add(new DateMention(nearest, shortDate.start(), shortDate.end(), true, null, shortDate.group()));
            claimed.add(new int[]{shortDate.start(), shortDate.end()});
            for (int i = shortDate.start(); i < shortDate.end(); i++) masked.setCharAt(i, ' ');
        }
        boolean ambiguous = PARTIAL_VN_DAY_MONTH.matcher(masked).find();

        parseDateTimePattern(text, ISO_DT, true, claimed, dateTimes, dates, times);
        parseDateTimePattern(text, VN_DT, false, claimed, dateTimes, dates, times);

        Matcher isoDate = ISO_DATE.matcher(text);
        while (isoDate.find()) {
            if (overlaps(claimed, isoDate.start(), isoDate.end())) continue;
            LocalDate parsed = parseStrictDate(isoDate.group(1), true);
            if (parsed == null) { ambiguous = true; continue; }
            dates.add(new DateMention(parsed, isoDate.start(), isoDate.end(), true, null, isoDate.group()));
            claimed.add(new int[]{isoDate.start(), isoDate.end()});
        }
        Matcher vnDate = VN_DATE.matcher(text);
        while (vnDate.find()) {
            if (overlaps(claimed, vnDate.start(), vnDate.end())) continue;
            LocalDate parsed = parseStrictDate(vnDate.group(1), false);
            if (parsed == null) { ambiguous = true; continue; }
            dates.add(new DateMention(parsed, vnDate.start(), vnDate.end(), true, null, vnDate.group()));
            claimed.add(new int[]{vnDate.start(), vnDate.end()});
        }
        Matcher longVn = LONG_VN_DATE.matcher(text);
        while (longVn.find()) {
            if (overlaps(claimed, longVn.start(), longVn.end())) continue;
            LocalDate parsed = parseStrictDate(longVn.group(1) + "/" + longVn.group(2) + "/" + longVn.group(3), false);
            if (parsed == null) { ambiguous = true; continue; }
            dates.add(new DateMention(parsed, longVn.start(), longVn.end(), true, null, longVn.group()));
            claimed.add(new int[]{longVn.start(), longVn.end()});
        }
        Matcher rel = RELATIVE_DAY.matcher(text);
        while (rel.find()) {
            if (overlaps(claimed, rel.start(), rel.end())) continue;
            RelativeMatch rm = interpretRelativeDay(rel.group(1), anchorDate);
            if (rm != null) {
                dates.add(new DateMention(rm.date(), rel.start(), rel.end(), false, rm.dayPart(), rel.group()));
                if (rm.dayPart() != null) dayParts.add(rm.dayPart());
                claimed.add(new int[]{rel.start(), rel.end()});
            }
        }

        if (AMBIGUOUS_TEMPORAL.matcher(text).find()) {
            // Standalone weekday combined with an exact date in the same turn (e.g. "thứ 6 ngày 03/10/2026") is allowed.
            boolean hasExplicitCalendarDate = dates.stream().anyMatch(DateMention::explicit);
            if (!hasExplicitCalendarDate || nonWeekdayAmbiguity(text)) {
                ambiguous = true;
            }
        }

        Matcher colonTime = CLOCK_COLON.matcher(text);
        while (colonTime.find()) {
            int colonEnd = colonTime.end();
            if (overlaps(claimed, colonTime.start(), colonEnd)) {
                // "7:30 sáng mai": the relative day already claimed the day-part word, the clock itself is still free.
                if (colonTime.group(4) == null) continue;
                colonEnd = colonTime.start(4);
                if (overlaps(claimed, colonTime.start(), colonEnd)) continue;
            }
            String before = text.substring(Math.max(0, colonTime.start() - 32), colonTime.start());
            if (Pattern.compile("(?iu)(?<![\\p{L}\\p{N}_])(?:bò|con|mã|thẻ|cattle|cow|tag)\\s+$").matcher(before).find()) {
                continue;
            }
            int hour = Integer.parseInt(colonTime.group(1));
            int minute = Integer.parseInt(colonTime.group(2));
            int second = colonTime.group(3) == null ? 0 : Integer.parseInt(colonTime.group(3));
            String meridiem = colonTime.group(4);
            Integer adjusted = adjustHourWithMeridiem(hour, meridiem);
            if (adjusted == null) { ambiguous = true; continue; }
            LocalTime t = LocalTime.of(adjusted, minute, second);
            String dp = normalizeDayPart(meridiem);
            if (dp != null && !"PM".equals(dp)) dayParts.add(dp);
            String cueWindow = before;
            times.add(new TimeMention(t, colonTime.start(), colonEnd, colonTime.group(3) != null, dp,
                    EXPLICIT_FINISH.matcher(cueWindow).find(),
                    !DEADLINE_LABEL.matcher(cueWindow).find() && RANGE_FINISH.matcher(cueWindow).find(),
                    cueWindow, colonTime.group()));
            claimed.add(new int[]{colonTime.start(), colonEnd});
        }
        Matcher enMeridiem = CLOCK_EN_MERIDIEM.matcher(text);
        while (enMeridiem.find()) {
            if (overlaps(claimed, enMeridiem.start(), enMeridiem.end())) continue;
            int hour = Integer.parseInt(enMeridiem.group(1));
            int minute = enMeridiem.group(2) == null ? 0 : Integer.parseInt(enMeridiem.group(2));
            Integer adjusted = adjustHourWithMeridiem(hour, enMeridiem.group(3));
            if (adjusted == null) { ambiguous = true; continue; }
            LocalTime t = LocalTime.of(adjusted, minute);
            String before = text.substring(Math.max(0, enMeridiem.start() - 32), enMeridiem.start());
            times.add(new TimeMention(t, enMeridiem.start(), enMeridiem.end(), false,
                    normalizeDayPart(enMeridiem.group(3)),
                    EXPLICIT_FINISH.matcher(before).find(),
                    !DEADLINE_LABEL.matcher(before).find() && RANGE_FINISH.matcher(before).find(),
                    before, enMeridiem.group()));
            claimed.add(new int[]{enMeridiem.start(), enMeridiem.end()});
        }
        Matcher vnHour = CLOCK_VN_HOUR.matcher(text);
        while (vnHour.find()) {
            int clockEnd = vnHour.end();
            if (overlaps(claimed, vnHour.start(), clockEnd)) {
                // "7h30 sáng mai": the relative day already claimed the day-part word, the hour itself is still free.
                if (vnHour.group(3) == null) continue;
                clockEnd = vnHour.start(3);
                if (overlaps(claimed, vnHour.start(), clockEnd)) continue;
            }
            String before = text.substring(Math.max(0, vnHour.start() - 24), vnHour.start());
            if (DURATION_PREFIX.matcher(before).find()) continue;
            int hour = Integer.parseInt(vnHour.group(1));
            int minute = vnHour.group(2) == null ? 0 : Integer.parseInt(vnHour.group(2));
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) { ambiguous = true; continue; }
            String meridiem = vnHour.group(3);
            Integer adjusted = adjustHourWithMeridiem(hour, meridiem);
            if (adjusted == null) { ambiguous = true; continue; }
            String dp = normalizeDayPart(meridiem);
            if (dp != null && !"PM".equals(dp)) dayParts.add(dp);
            String cueWindow = text.substring(Math.max(0, vnHour.start() - 32), vnHour.start());
            times.add(new TimeMention(LocalTime.of(adjusted, minute), vnHour.start(), clockEnd, false, dp,
                    EXPLICIT_FINISH.matcher(cueWindow).find(),
                    !DEADLINE_LABEL.matcher(cueWindow).find() && RANGE_FINISH.matcher(cueWindow).find(),
                    cueWindow, vnHour.group()));
            claimed.add(new int[]{vnHour.start(), clockEnd});
        }

        // Require an adjacent, already validated clock. A clock elsewhere in a
        // sentence about "1/2 kg" or a tag ending in "-14/12" is not evidence.
        Matcher beforeClock = BEFORE_CLOCK.matcher(text);
        while (beforeClock.find()) {
            int clockStart = beforeClock.end();
            if (overlaps(claimed, beforeClock.start(), clockStart)
                    || times.stream().noneMatch(time -> time.start() == clockStart)) continue;
            LocalDate day = nearestDayMonth(Integer.parseInt(beforeClock.group(1)),
                    Integer.parseInt(beforeClock.group(2)), anchorDate);
            if (day == null) {
                ambiguous = true;
                continue;
            }
            int end = beforeClock.end(2);
            dates.add(new DateMention(day, beforeClock.start(), end, true, null, text.substring(beforeClock.start(), end)));
            for (int i = beforeClock.start(); i < end; i++) masked.setCharAt(i, ' ');
        }
        ambiguous |= PARTIAL_DATE.matcher(masked).find();

        Matcher dpMatcher = DAY_PART_WORD.matcher(text);
        while (dpMatcher.find()) {
            String dp = normalizeDayPart(dpMatcher.group(1));
            if (dp != null) dayParts.add(dp);
        }

        dates.sort(Comparator.comparingInt(DateMention::start));
        times.sort(Comparator.comparingInt(TimeMention::start));
        inheritAfternoon(times);
        dateTimes.sort(Comparator.comparingInt(DateTimeMention::start));

        boolean contradiction = hasDayPartTimeConflict(dayParts, times);
        return new ParsedTurnTime(anchorDate, List.copyOf(dates), List.copyOf(times), List.copyOf(dateTimes),
                Set.copyOf(dayParts), ambiguous, contradiction);
    }

    private static boolean nonWeekdayAmbiguity(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("tuần ") || lower.contains("tháng ") || lower.contains("năm ")
                || lower.contains("cuối tuần") || lower.contains("vài ngày")
                || lower.contains("next week") || lower.contains("next month") || lower.contains("next year")
                || lower.contains("this week") || lower.contains("this month") || lower.contains("later")
                || lower.contains("soon") || lower.contains("sometime");
    }

    static boolean hasDayPartTimeConflict(Set<String> dayParts, List<TimeMention> times) {
        if (times.isEmpty() || dayParts.isEmpty()) {
            return false;
        }
        if (times.size() == 1) {
            TimeMention single = times.getFirst();
            return dayParts.stream().anyMatch(dp -> conflictsWithDayPart(dp, single));
        }
        if (dayParts.size() == 1) {
            String dp = dayParts.iterator().next();
            return times.stream().anyMatch(tm -> conflictsWithDayPart(dp, tm));
        }
        return false;
    }

    private static boolean conflictsWithDayPart(String dp, TimeMention tm) {
        if (tm.dayPart() != null && !"PM".equals(tm.dayPart()) && !tm.dayPart().equals(dp)) return true;
        if (tm.dayPart() != null && "PM".equals(tm.dayPart()) && "AM".equals(dp)) return true;
        int h = tm.time().getHour();
        if ("AM".equals(dp) && h >= 13) return true;
        if ("PM_AFTERNOON".equals(dp) && h < 12) return true;
        return "PM_EVENING".equals(dp) && h < 17 && h != 0;
    }

    private static void parseDateTimePattern(String text, Pattern pattern, boolean iso, List<int[]> claimed,
                                             List<DateTimeMention> dateTimes, List<DateMention> dates, List<TimeMention> times) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            if (overlaps(claimed, m.start(), m.end())) continue;
            // Let the ordinary date and clock matchers handle the suffix together.
            // Claiming only "3:30" here would silently turn 3:30 pm into 03:30.
            if (CLOCK_SUFFIX.matcher(text).region(m.end(), text.length()).lookingAt()) continue;
            LocalDate date = parseStrictDate(m.group(1), iso);
            String rawTime = m.group(2);
            LocalTime time = parseStrictTime(rawTime);
            if (date == null || time == null) continue;
            LocalDateTime dt = LocalDateTime.of(date, time);
            String before = text.substring(Math.max(0, m.start() - 32), m.start());
            boolean finishCue = EXPLICIT_FINISH.matcher(before).find();
            boolean rangeCue = !DEADLINE_LABEL.matcher(before).find() && RANGE_FINISH.matcher(before).find();
            dateTimes.add(new DateTimeMention(dt, m.start(), m.end(), true, finishCue, rangeCue, before));
            dates.add(new DateMention(date, m.start(), m.end(), true, null, m.group(1)));
            boolean hasSeconds = rawTime.indexOf(':') != rawTime.lastIndexOf(':');
            times.add(new TimeMention(time, m.start(), m.end(), hasSeconds, null, finishCue, rangeCue, before, rawTime));
            claimed.add(new int[]{m.start(), m.end()});
        }
    }

    /** The day/month occurrence closest to today, so "ngày 8/12" said in December means this December. */
    private static LocalDate nearestDayMonth(int day, int month, LocalDate anchor) {
        LocalDate best = null;
        for (int year = anchor.getYear() - 1; year <= anchor.getYear() + 1; year++) {
            try {
                LocalDate candidate = LocalDate.of(year, month, day);
                if (best == null || Math.abs(java.time.temporal.ChronoUnit.DAYS.between(candidate, anchor))
                        < Math.abs(java.time.temporal.ChronoUnit.DAYS.between(best, anchor))) best = candidate;
            } catch (DateTimeException impossible) {
                // 31/02 or month 13 in this year: skip it.
            }
        }
        return best;
    }

    /**
     * "bắt đầu 2h30 chiều, xong 3h30": a later time with no day part that would otherwise fall before the afternoon
     * start can only mean the same afternoon, so it is read as 15:30.
     */
    private static void inheritAfternoon(List<TimeMention> times) {
        for (int i = 1; i < times.size(); i++) {
            TimeMention previous = times.get(i - 1);
            TimeMention current = times.get(i);
            if (current.dayPart() != null || previous.dayPart() == null || !previous.dayPart().startsWith("PM")) continue;
            if (current.time().getHour() < 1 || current.time().getHour() > 11 || !current.time().isBefore(previous.time())) continue;
            LocalTime shifted = current.time().plusHours(12);
            if (shifted.isBefore(previous.time())) continue;
            times.set(i, new TimeMention(shifted, current.start(), current.end(), current.hasSeconds(), previous.dayPart(),
                    current.finishCue(), current.rangeCue(), current.prefixWindow(), current.raw()));
        }
    }

    private static LocalDate parseStrictDate(String raw, boolean iso) {
        String[] part = raw.split("[-/.]");
        if (part.length != 3) return null;
        try {
            int a = Integer.parseInt(part[0]);
            int b = Integer.parseInt(part[1]);
            int c = Integer.parseInt(part[2]);
            // LocalDate.of rejects 31/02 and month 13, so impossible dates stay ambiguous instead of guessed.
            return iso ? LocalDate.of(a, b, c) : LocalDate.of(c, b, a);
        } catch (NumberFormatException | DateTimeException invalid) {
            return null;
        }
    }

    private static LocalTime parseStrictTime(String raw) {
        try {
            return LocalTime.parse(raw.charAt(1) == ':' ? "0" + raw : raw);
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    private static boolean overlaps(List<int[]> claimed, int start, int end) {
        for (int[] range : claimed) {
            if (start < range[1] && end > range[0]) return true;
        }
        return false;
    }

    private record RelativeMatch(LocalDate date, String dayPart) { }

    private static RelativeMatch interpretRelativeDay(String raw, LocalDate anchor) {
        String lower = raw.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        String dp = null;
        if (lower.contains("morning") || lower.contains("sáng")) dp = "AM";
        else if (lower.contains("afternoon") || lower.contains("chiều")) dp = "PM_AFTERNOON";
        else if (lower.contains("evening") || lower.contains("night") || lower.contains("tối") || lower.contains("đêm")) dp = "PM_EVENING";

        if (lower.contains("day after tomorrow") || lower.equals("ngày mốt") || lower.equals("mốt") || lower.equals("ngày kia")) {
            return new RelativeMatch(anchor.plusDays(2), dp);
        }
        if (lower.contains("day before yesterday") || lower.equals("hôm kia") || lower.equals("ngày hôm kia")) {
            return new RelativeMatch(anchor.minusDays(2), dp);
        }
        if (lower.contains("tomorrow") || lower.contains("mai")) {
            return new RelativeMatch(anchor.plusDays(1), dp);
        }
        if (lower.contains("yesterday") || lower.contains("qua") || lower.equals("last night")) {
            return new RelativeMatch(anchor.minusDays(1), dp);
        }
        if (lower.contains("today") || lower.contains("tonight") || lower.contains("this ")
                || lower.contains("nay")) {
            return new RelativeMatch(anchor, dp);
        }
        return null;
    }

    private static Integer adjustHourWithMeridiem(int hour, String meridiem) {
        if (hour < 0 || hour > 23) return null;
        if (meridiem == null || meridiem.isBlank()) return hour;
        String m = meridiem.toLowerCase(Locale.ROOT).trim();
        return switch (m) {
            case "am", "sáng" -> {
                if (hour > 12) yield null;
                yield hour == 12 && m.equals("am") ? 0 : (hour == 12 ? 12 : hour);
            }
            case "trưa" -> (hour >= 11 && hour <= 13) ? hour : null;
            case "chiều" -> {
                // "7 giờ chiều" is how many people say 19:00; it can only mean the evening, never 07:00.
                if (hour >= 1 && hour <= 7) yield hour + 12;
                if (hour >= 13 && hour <= 18) yield hour;
                yield null;
            }
            case "tối", "đêm" -> {
                if (hour >= 6 && hour <= 11) yield hour + 12;
                if (hour >= 18 && hour <= 23) yield hour;
                if (hour == 12 && m.equals("đêm")) yield 0;
                yield null;
            }
            case "pm" -> {
                if (hour > 12 || hour == 0) yield null;
                yield hour == 12 ? 12 : hour + 12;
            }
            default -> hour;
        };
    }

    private static String normalizeDayPart(String token) {
        if (token == null || token.isBlank()) return null;
        return switch (token.toLowerCase(Locale.ROOT).trim()) {
            case "am", "sáng", "morning" -> "AM";
            case "chiều", "afternoon" -> "PM_AFTERNOON";
            case "pm" -> "PM";
            case "tối", "đêm", "evening", "night", "tonight" -> "PM_EVENING";
            default -> null;
        };
    }
}
