package com.smartcattle.core_service.domain.agent.dialogue;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic clean-up of how people really type farm requests, applied once when a turn enters the draft
 * context. It never guesses a value: it only rewrites everyday spellings into the form the grounding checks read
 * ("6 giờ rưỡi" to 6:30, "2 ký rưỡi" to 2,5 ký, "nửa tiếng" to 30 phút, accent-less "chieu mai" to "chiều mai").
 * Restoring accents is limited to words next to a clock time or a relative day, so ordinary words such as
 * "tôi", "sang chuồng" or "một lần" typed without accents are left alone.
 */
final class AgentInputNormalizer {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String NOT_WORD = "(?<![\\p{L}\\p{N}_])";
    private static final String END_WORD = "(?![\\p{L}\\p{N}_])";

    // Same-length accent restoration next to times and relative days.
    private static final Pattern HOUR_THEN_PART = Pattern.compile(
            "(\\d\\s*(?:h|g|giờ|gio)(?:\\s*\\d{1,2})?(?:\\s*(?:phút|phut|p))?\\s*)(sang|trua|chieu|toi|dem)" + END_WORD
                    + "(?!\\s+(?:chuong|chuồng|kho|bai|bãi|trai|trại))", FLAGS);
    private static final Pattern PART_THEN_DAY = Pattern.compile(
            NOT_WORD + "(sang|trua|chieu|dem)(\\s+)(mai|nay|qua)" + END_WORD, FLAGS);
    private static final Pattern EVENING_THEN_DAY = Pattern.compile(
            NOT_WORD + "(toi)(\\s+)(mai|nay)" + END_WORD, FLAGS);
    private static final Pattern NGAY_DAY = Pattern.compile(
            NOT_WORD + "ngay(\\s+)(mai|mot|kia|hom\\s+(?:nay|qua|kia))" + END_WORD, FLAGS);
    private static final Pattern HOM_DAY = Pattern.compile(NOT_WORD + "hom(\\s+)(qua|nay|kia)" + END_WORD, FLAGS);
    private static final Pattern GIO = Pattern.compile("(\\d)(\\s*)gio" + END_WORD, FLAGS);
    private static final Pattern PHUT = Pattern.compile("(\\d)(\\s*)phut" + END_WORD, FLAGS);
    private static final Pattern RUOI = Pattern.compile("(\\d\\s*(?:h|g|giờ|gio|ky|ký|kg|tieng|tiếng)\\s*)ruoi" + END_WORD, FLAGS);
    private static final Pattern KY = Pattern.compile("(\\d)(\\s*)ky" + END_WORD, FLAGS);
    private static final Pattern TIENG = Pattern.compile("(\\d)(\\s*)tieng" + END_WORD, FLAGS);

    // Abbreviations (length changes are fine here).
    private static final Pattern BUA_QUA = Pattern.compile(NOT_WORD + "bữa\s+qua" + END_WORD, FLAGS);
    private static final Pattern H_QUA = Pattern.compile(NOT_WORD + "hqua" + END_WORD, FLAGS);
    private static final Pattern H_NAY = Pattern.compile(NOT_WORD + "hnay" + END_WORD, FLAGS);
    private static final Pattern H_KIA = Pattern.compile(NOT_WORD + "hkia" + END_WORD, FLAGS);

    // Spoken fractions and durations.
    private static final Pattern HALF_HOUR_CLOCK = Pattern.compile(
            NOT_WORD + "(\\d{1,2})\\s*(?:giờ|h|g)\\s*rưỡi" + END_WORD, FLAGS);
    private static final Pattern SHORT_HALF_CLOCK = Pattern.compile(
            NOT_WORD + "(\\d{1,2})\\s+(?:rưỡi|ruoi)(?=\\s+(?:sáng|trưa|chiều|tối|đêm|sang|trua|chieu|toi|dem)" + END_WORD + ")", FLAGS);
    private static final Pattern QUARTER_TO_CLOCK = Pattern.compile(
            NOT_WORD + "(\\d{1,2})\\s*(?:giờ|h|g)\\s*k[ée]m\\s*(\\d{1,2})" + END_WORD, FLAGS);
    private static final Pattern HALF_UNIT = Pattern.compile(
            NOT_WORD + "(\\d+)\\s*(ký|kí|kg)\\s*rưỡi" + END_WORD, FLAGS);
    private static final Pattern HALF_KG = Pattern.compile(NOT_WORD + "nửa\\s*(ký|kí|kg)" + END_WORD, FLAGS);
    private static final Pattern HOURS_AND_HALF = Pattern.compile(
            NOT_WORD + "(\\d+)\\s*tiếng\\s*rưỡi" + END_WORD, FLAGS);
    private static final Pattern HALF_HOUR = Pattern.compile(NOT_WORD + "(?:nửa\\s*tiếng|nua\\s+tieng)" + END_WORD, FLAGS);
    private static final Pattern HOURS_LONG = Pattern.compile(NOT_WORD + "(\\d+)\\s*tiếng(?!\\s*\\d)" + END_WORD, FLAGS);
    private static final Pattern DOTTED_PERIOD = Pattern.compile("(?<=\\d)\\h*([ap])\\.\\h*m\\.?" + END_WORD, FLAGS);
    private static final Pattern REDUNDANT_PM = Pattern.compile(NOT_WORD + "((?:1[3-9]|2[0-3]):[0-5]\\d)\\h*pm" + END_WORD, FLAGS);
    private static final Pattern MINUTES_P = Pattern.compile(NOT_WORD + "(\\d{1,3})\\s*(?:p|')" + END_WORD, FLAGS);
    private static final Pattern APPROXIMATE = Pattern.compile(
            NOT_WORD + "(?:tầm|chừng|khoảng\\s+chừng|khoảng|độ|cỡ)\\s+(?=\\d+\\s*(?:phút|tiếng))", FLAGS);

    private static final Pattern CLOCK_MINUTES_P = Pattern.compile(
            "(\\d{1,2}\\s*(?:h|g)\\s*\\d{1,2})\\s*p" + END_WORD, FLAGS);
    private static final String NUMBER_WORD =
            "(?:không|một|mốt|hai|ba|bốn|tư|năm|lăm|nhăm|sáu|bảy|tám|chín|mười|mươi|chục|trăm|lẻ|linh)";
    private static final Pattern SPOKEN_RUN = Pattern.compile(
            NOT_WORD + NUMBER_WORD + "(?:\\s+" + NUMBER_WORD + ")*" + END_WORD, FLAGS);
    private static final Pattern UNIT_AFTER = Pattern.compile("^\\s*(?:giờ|phút|ký|kí|kg|tiếng|p|rưỡi(?=\\s+(?:sáng|trưa|chiều|tối|đêm)))" + END_WORD, FLAGS);
    private static final Pattern HOUR_BEFORE = Pattern.compile("(?:giờ|h)\\s*$", FLAGS);
    private static final java.util.Map<String, Integer> DIGIT = java.util.Map.ofEntries(
            java.util.Map.entry("không", 0), java.util.Map.entry("một", 1), java.util.Map.entry("mốt", 1),
            java.util.Map.entry("hai", 2), java.util.Map.entry("ba", 3), java.util.Map.entry("bốn", 4),
            java.util.Map.entry("tư", 4), java.util.Map.entry("năm", 5), java.util.Map.entry("lăm", 5),
            java.util.Map.entry("nhăm", 5), java.util.Map.entry("sáu", 6), java.util.Map.entry("bảy", 7),
            java.util.Map.entry("tám", 8), java.util.Map.entry("chín", 9));


    /** Unaccented spelling to accented spelling for farm words the grounding and safety checks look for. */
    private static final String[][] DOMAIN_WORDS = {
            {"ve sinh", "vệ sinh"}, {"cham soc", "chăm sóc"}, {"kiem tra", "kiểm tra"}, {"chuong", "chuồng"},
            {"cho an", "cho ăn"}, {"mot lan", "một lần"}, {"mot bua", "một bữa"}, {"hang ngay", "hằng ngày"},
            {"moi ngay", "mỗi ngày"}, {"ghi can", "ghi cân"}, {"can nang", "cân nặng"}, {"can con", "cân con"},
            {"can bo", "cân bò"}, {"chuyen chuong", "chuyển chuồng"}, {"chuyen bo", "chuyển bò"},
            {"chuyen con", "chuyển con"}, {"dieu chuyen", "điều chuyển"}, {"tiem phong", "tiêm phòng"},
            {"vac xin", "vắc xin"}, {"khang sinh", "kháng sinh"}, {"dieu tri", "điều trị"}, {"ke don", "kê đơn"},
            {"chan doan", "chẩn đoán"}, {"thanh toan", "thanh toán"}, {"tra tien", "trả tiền"}, {"xoa", "xóa"},
            {"huy bo", "hủy bỏ"}, {"thoi dung", "thôi đừng"}, {"han chot", "hạn chót"}, {"ban den", "bận đến"},
            {"du kien", "dự kiến"}, {"ket thuc", "kết thúc"}, {"hoan tat", "hoàn tất"}, {"uu tien cao", "ưu tiên cao"},
            {"khan cap", "khẩn cấp"}, {"co kho", "cỏ khô"}, {"bat dau", "bắt đầu"}, {"chuyen", "chuyển"}};
    private static final java.util.List<Pattern> DOMAIN_PATTERNS = java.util.Arrays.stream(DOMAIN_WORDS)
            // "can bo" must not eat the start of a tag such as "BO-001".
            .map(w -> Pattern.compile(NOT_WORD + w[0].replace(" ", "\\s+") + END_WORD
                    + (w[0].endsWith(" bo") ? "(?!\\s*[-_]?\\s*\\d)" : ""), FLAGS)).toList();
    private static final Pattern LUC_BEFORE_NUMBER = Pattern.compile(NOT_WORD + "luc(?=\\s*\\d)", FLAGS);
    private static final Pattern NGAY_BEFORE_NUMBER = Pattern.compile(NOT_WORD + "ngay(?=\\s+\\d)", FLAGS);
    private static final String CLOCK_TEXT =
            "\\d{1,2}(?::\\d{2}|\\s*(?:h|g|giờ)(?:\\s*\\d{1,2})?)(?:\\s*(?:sáng|trưa|chiều|tối|đêm))?";
    // A bare half hour is a clock only next to a start with a period and a finish cue.
    private static final Pattern SHORT_HALF_FINISH = Pattern.compile(
            NOT_WORD + "((?:bắt\\s+đầu|từ)\\s+(?:lúc\\s+)?" + CLOCK_TEXT
                    + "(?<=sáng|trưa|chiều|tối|đêm)\\h*[,;]?\\h*(?:dự\\s+kiến\\s+)?"
                    + "(?:xong|kết\\s+thúc|đến)\\s+(?:lúc\\s+)?)(1[0-2]|0?[1-9])\\s+(?:rưỡi|ruoi)"
                    + "(?=\\h*(?:$|[,;.!]|hạn\\b))", FLAGS);
    // The dash is a range only in a scheduling context, not an ISO offset or a farm code.
    private static final Pattern CLOCK_RANGE = Pattern.compile(
            "(?<![\\p{L}\\p{N}_/.-])((?:\\d{1,2}/\\d{1,2}|lúc|từ|from|at)\\h+"
                    + "(?:[01]?\\d|2[0-3]):[0-5]\\d)\\h*[-–—]\\h*(?=(?:[01]?\\d|2[0-3]):[0-5]\\d\\b)", FLAGS);
    private static final Pattern TIME_THEN_DONE = Pattern.compile(
            NOT_WORD + "(" + CLOCK_TEXT + ")\\s+(?:làm\\s+)?xong" + END_WORD, FLAGS);

    private static final Pattern CAN_BEFORE_TAG = Pattern.compile(NOT_WORD + "can(?=\\s+bo\\s*[-_]?\\s*\\d)", FLAGS);
    private static final Pattern AN_BEFORE_AMOUNT = Pattern.compile(
            "(" + NOT_WORD + "cho\\s+(?:\\S+\\s+){1,3}?)an(?=\\s+\\d)", FLAGS);

    private static final Pattern CAN_AFTER_TAG = Pattern.compile(
            "(" + NOT_WORD + "[A-Za-z]{1,6}-?\\d{1,6}\\s{1,3})can(?=\\s+(?:lúc|luc|hôm|hom|\\d))", FLAGS);
    private static final Pattern LAN_AFTER_NUMBER = Pattern.compile("(" + NOT_WORD + "\\d{1,2})\\s*lan" + END_WORD, FLAGS);
    private static final Pattern APPROX_BEFORE_CLOCK = Pattern.compile(
            NOT_WORD + "(?:khoảng|tầm|chừng|độ|cỡ)\\s+(?=\\d{1,2}\\s*(?:h|g|giờ)(?:\\s*\\d{1,2})?\\s*(?:sáng|trưa|chiều|tối|đêm))", FLAGS);
    private static final Pattern CLOCK_THEN_LABEL = Pattern.compile(
            "(" + NOT_WORD + CLOCK_TEXT + ")\\s+(bắt\\s+đầu|dự\\s+kiến\\s+(?:làm\\s+)?xong)" + END_WORD, FLAGS);
    private static final Pattern LABEL_BEFORE = Pattern.compile(
            "(?:đầu|lúc|xong|hạn|đến|kiến|chót|at|until)\\s*[:=]?\\s*$", FLAGS);

    /** "7 giờ sáng bắt đầu, 8 giờ dự kiến xong": a label written after its time moves in front of it, once. */
    private static String moveTrailingLabels(String text) {
        Matcher m = CLOCK_THEN_LABEL.matcher(text);
        StringBuilder out = new StringBuilder();
        int lastEnd = -1;
        while (m.find()) {
            String before = text.substring(Math.max(0, m.start() - 12), m.start());
            // A label that directly follows the previous time belongs to that time, not to this one.
            boolean belongsToPrevious = lastEnd >= 0 && text.substring(lastEnd, m.start()).isBlank();
            boolean alreadyLabelled = !belongsToPrevious && LABEL_BEFORE.matcher(before).find();
            lastEnd = m.end();
            m.appendReplacement(out, Matcher.quoteReplacement(alreadyLabelled ? m.group() : m.group(2) + " " + m.group(1)));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String restoreDomainWords(String text) {
        String s = text;
        for (int i = 0; i < DOMAIN_PATTERNS.size(); i++) {
            s = DOMAIN_PATTERNS.get(i).matcher(s).replaceAll(Matcher.quoteReplacement(DOMAIN_WORDS[i][1]));
        }
        s = CAN_BEFORE_TAG.matcher(s).replaceAll("cân");
        s = AN_BEFORE_AMOUNT.matcher(s).replaceAll("$1ăn");
        s = LUC_BEFORE_NUMBER.matcher(s).replaceAll("lúc");
        s = CAN_AFTER_TAG.matcher(s).replaceAll("$1cân");
        s = LAN_AFTER_NUMBER.matcher(s).replaceAll("$1 lần");
        s = APPROX_BEFORE_CLOCK.matcher(s).replaceAll("");
        s = NGAY_BEFORE_NUMBER.matcher(s).replaceAll("ngày");
        return s;
    }

    private AgentInputNormalizer() { }

    /**
     * "sáu giờ ba mươi", "hai ký rưỡi", "ba mươi phút", "hai trăm lẻ bốn ký": a run of number words is turned into digits
     * only when a unit follows it or it follows "giờ". Anything else ("năm 2026", "ba tôi") is left alone.
     */
    private static String spokenNumbers(String text) {
        Matcher m = SPOKEN_RUN.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            boolean unitAfter = UNIT_AFTER.matcher(text.substring(m.end())).find();
            boolean hourBefore = HOUR_BEFORE.matcher(text.substring(0, m.start())).find();
            Integer value = unitAfter || hourBefore ? parseSpoken(m.group().toLowerCase(java.util.Locale.ROOT).split("\\s+")) : null;
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? m.group() : String.valueOf(value)));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Parses 0 to 999 ("mười lăm", "hai mươi mốt", "bốn mươi lăm", "hai trăm lẻ bốn"); null when the words do not form a number. */
    private static Integer parseSpoken(String[] words) {
        int i = 0;
        int value = 0;
        if (words.length >= 2 && DIGIT.containsKey(words[0]) && "trăm".equals(words[1])) {
            value = DIGIT.get(words[0]) * 100;
            i = 2;
            if (i == words.length) return value;
            if ("lẻ".equals(words[i]) || "linh".equals(words[i])) {
                i++;
                return i == words.length - 1 && DIGIT.containsKey(words[i]) ? value + DIGIT.get(words[i]) : null;
            }
        }
        if (i == words.length) return null;
        if (words.length == 2 && DIGIT.containsKey(words[0]) && DIGIT.get(words[0]) >= 1
                && ("lăm".equals(words[1]) || "nhăm".equals(words[1]))) {
            return DIGIT.get(words[0]) * 10 + 5; // "bốn lăm" is 45 when it follows an hour
        }
        if (words.length >= 2 && DIGIT.containsKey(words[0]) && "chục".equals(words[1])) {
            // "năm chục" is 50, "hai chục rưỡi" is not handled: only an optional trailing digit.
            int tens = DIGIT.get(words[0]) * 10;
            if (words.length == 2) return tens;
            return words.length == 3 && DIGIT.containsKey(words[2]) ? tens + DIGIT.get(words[2]) : null;
        }
        if ("mười".equals(words[i])) {
            value += 10;
            i++;
        } else if (i + 1 < words.length && DIGIT.containsKey(words[i]) && "mươi".equals(words[i + 1]) && DIGIT.get(words[i]) >= 2) {
            value += DIGIT.get(words[i]) * 10;
            i += 2;
        } else if (DIGIT.containsKey(words[i]) && !"trăm".equals(words[i])) {
            value += DIGIT.get(words[i]);
            i++;
            return i == words.length ? value : null;
        } else {
            return null;
        }
        if (i == words.length) return value;
        return i == words.length - 1 && DIGIT.containsKey(words[i]) ? value + DIGIT.get(words[i]) : null;
    }

    static String normalize(String text) {
        if (text == null || text.isBlank()) return text;
        // Resolve p.m. before the Vietnamese shorthand "30p" can consume its p.
        String s = DOTTED_PERIOD.matcher(text).replaceAll(" $1m");
        s = REDUNDANT_PM.matcher(s).replaceAll("$1");
        s = CLOCK_RANGE.matcher(s).replaceAll("$1 đến ");
        s = restoreDomainWords(s);
        s = spokenNumbers(s);
        s = replaceGroup(s, CLOCK_MINUTES_P, "$1");
        s = replaceGroup(s, GIO, "$1$2giờ");
        s = replaceGroup(s, PHUT, "$1$2phút");
        s = replaceGroup(s, KY, "$1$2ký");
        s = replaceGroup(s, TIENG, "$1$2tiếng");
        s = replaceGroup(s, RUOI, "$1rưỡi");
        s = SHORT_HALF_CLOCK.matcher(s).replaceAll("$1 giờ 30");
        s = replaceGroup(s, NGAY_DAY, null, m -> "ngày" + m.group(1) + restoreDayWord(m.group(2)));
        s = replaceGroup(s, HOM_DAY, "hôm$1$2");
        s = replaceGroup(s, PART_THEN_DAY, null, m -> restorePart(m.group(1)) + m.group(2) + m.group(3));
        s = replaceGroup(s, EVENING_THEN_DAY, "tối$2$3");
        s = replaceGroup(s, HOUR_THEN_PART, null, m -> m.group(1) + restorePart(m.group(2)));
        s = H_QUA.matcher(s).replaceAll("hôm qua");
        s = BUA_QUA.matcher(s).replaceAll("hôm qua");
        s = H_NAY.matcher(s).replaceAll("hôm nay");
        s = H_KIA.matcher(s).replaceAll("hôm kia");

        s = replaceGroup(s, QUARTER_TO_CLOCK, null, AgentInputNormalizer::quarterTo);
        s = replaceGroup(s, HALF_HOUR_CLOCK, "$1:30");
        s = SHORT_HALF_FINISH.matcher(s).replaceAll("$1$2:30");
        s = replaceGroup(s, HALF_UNIT, "$1,5 $2");
        s = replaceGroup(s, HALF_KG, "0,5 $1");
        s = replaceGroup(s, HOURS_AND_HALF, null, m -> (Integer.parseInt(m.group(1)) * 60 + 30) + " phút");
        s = HALF_HOUR.matcher(s).replaceAll("30 phút");
        s = replaceGroup(s, HOURS_LONG, null, m -> Integer.parseInt(m.group(1)) * 60 + " phút");
        s = replaceGroup(s, MINUTES_P, "$1 phút");
        s = APPROXIMATE.matcher(s).replaceAll("");
        // Last, once day-part words carry their accents: a label written after its time moves in front of it.
        s = TIME_THEN_DONE.matcher(s).replaceAll("xong lúc $1");
        return moveTrailingLabels(s);
    }

    private static String quarterTo(Matcher m) {
        int hour = Integer.parseInt(m.group(1));
        int minus = Integer.parseInt(m.group(2));
        // Unsupported combinations are left exactly as typed so the parser asks instead of guessing.
        if (hour < 1 || hour > 23 || minus < 1 || minus > 59) return m.group();
        return (hour - 1) + ":" + String.format("%02d", 60 - minus);
    }

    private static String restorePart(String word) {
        return switch (word.toLowerCase(java.util.Locale.ROOT)) {
            case "sang" -> "sáng";
            case "trua" -> "trưa";
            case "chieu" -> "chiều";
            case "toi" -> "tối";
            case "dem" -> "đêm";
            default -> word;
        };
    }

    private static String restoreDayWord(String words) {
        String lower = words.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        return switch (lower) {
            case "mot" -> "mốt";
            default -> words.replaceAll("(?i)hom", "hôm");
        };
    }

    private static String replaceGroup(String input, Pattern pattern, String replacement) {
        return pattern.matcher(input).replaceAll(replacement);
    }

    private static String replaceGroup(String input, Pattern pattern, String ignored,
                                       java.util.function.Function<Matcher, String> fn) {
        Matcher m = pattern.matcher(input);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(fn.apply(m)));
        m.appendTail(out);
        return out.toString();
    }
}
