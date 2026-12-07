package com.smartcattle.core_service.domain.agent.dialogue;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * People type a tag as "bo002", "bo 002", "BO 2" or "bo-2" for the code BO-002. The farm lookup compares codes
 * exactly, so the lookup text is widened with those spellings, and a token is rewritten to the farm's real code only
 * when exactly one active cattle code has the same letters and the same number (leading zeros ignored).
 */
final class AgentCattleCodeVariants {
    private static final Pattern TOKEN = Pattern.compile(
            "(?<![\\p{L}\\p{N}])([A-Za-z]{1,6})(?:\\s*[-_]\\s*|\\s+|(?=\\d))(\\d{1,6})(?![\\p{L}\\p{N}])");
    private static final Pattern CODE_SHAPE = Pattern.compile("^([A-Za-z]{1,6})\\W*0*(\\d+)$");
    private static final int MAX_LOOKUP_TEXT = 4000;

    private AgentCattleCodeVariants() { }

    /** Extra spellings appended to the lookup text only; the user's own text is never changed by this method. */
    static String variants(String evidence) {
        if (evidence == null || evidence.isBlank()) return "";
        Set<String> out = new LinkedHashSet<>();
        Matcher m = TOKEN.matcher(evidence);
        int total = 0;
        while (m.find() && total < MAX_LOOKUP_TEXT) {
            String letters = m.group(1);
            String digits = m.group(2).replaceFirst("^0+(?=\\d)", "");
            for (String l : new String[]{letters, letters.toUpperCase(java.util.Locale.ROOT), letters.toLowerCase(java.util.Locale.ROOT)}) {
                for (String sep : new String[]{"-", "", " ", "_"}) {
                    for (int width = digits.length(); width <= 5; width++) {
                        String candidate = l + sep + "0".repeat(width - digits.length()) + digits;
                        if (out.add(candidate)) total += candidate.length() + 1;
                    }
                }
            }
        }
        return String.join(" ", out);
    }

    /** Rewrites loosely typed tags to the one matching farm code; ambiguous or unknown tags stay as typed. */
    static String canonicalize(String text, java.util.Collection<String> farmCodes) {
        if (text == null || text.isBlank() || farmCodes == null || farmCodes.isEmpty()) return text;
        Map<String, String> byKey = new HashMap<>();
        Set<String> ambiguous = new LinkedHashSet<>();
        for (String code : farmCodes) {
            String key = key(code);
            if (key == null) continue;
            if (byKey.putIfAbsent(key, code) != null && !byKey.get(key).equals(code)) ambiguous.add(key);
        }
        if (byKey.isEmpty()) return text;
        Matcher m = TOKEN.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String key = (m.group(1) + m.group(2).replaceFirst("^0+(?=\\d)", "")).toLowerCase(java.util.Locale.ROOT);
            String code = ambiguous.contains(key) ? null : byKey.get(key);
            m.appendReplacement(out, Matcher.quoteReplacement(code == null ? m.group() : code));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String key(String code) {
        if (code == null) return null;
        Matcher shape = CODE_SHAPE.matcher(code.trim());
        return shape.matches() ? (shape.group(1) + shape.group(2)).toLowerCase(java.util.Locale.ROOT) : null;
    }
}
