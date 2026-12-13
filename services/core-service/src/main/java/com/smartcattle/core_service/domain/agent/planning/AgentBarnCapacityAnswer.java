package com.smartcattle.core_service.domain.agent.planning;

import java.text.Normalizer;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** A named barn's capacity is a catalog value, not the number of cattle currently inside. */
final class AgentBarnCapacityAnswer {
    private static final Pattern CAPACITY = Pattern.compile(
            "@ (?:(?:co )?suc chua(?: toi da)?(?: la)?|chua(?: toi da)?(?: duoc)?(?: toi da)?|"
                    + "nuoi toi da(?: duoc)?) (?:bao nhieu|may) (?:con(?: bo)?|bo|cho)"
                    + "|suc chua(?: toi da)?(?: cua)? @ (?:la )?(?:bao nhieu|may)(?: con| cho)?"
                    + "|(?:what is the capacity of|how many cattle can) @(?: hold)?");
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "(?:the |vay )?con @(?: thi sao)?|@ thi sao|(?:what|how) about @");

    private AgentBarnCapacityAnswer() {}

    static Optional<String> answer(String question, String previousQuestion, JsonNode rows, Locale locale) {
        boolean vi = "vi".equals(locale.getLanguage());
        if ((!vi && !"en".equals(locale.getLanguage())) || question == null) return Optional.empty();
        boolean followsCapacity = previousQuestion != null && rows.valueStream()
                .map(row -> row.path("name").asString())
                .anyMatch(name -> !name.isBlank() && CAPACITY.matcher(withName(previousQuestion, name)).matches());
        JsonNode match = null;
        for (JsonNode row : rows) {
            String name = row.path("name").asString();
            if (name.isBlank()) continue;
            String wording = withName(question, name);
            if (!CAPACITY.matcher(wording).matches()
                    && !(followsCapacity && FOLLOW_UP.matcher(wording).matches())) continue;
            if (match != null) return Optional.empty();
            match = row;
        }
        if (match == null) return Optional.empty();
        var capacity = match.path("capacity");
        if (!capacity.isIntegralNumber() || !capacity.canConvertToInt() || capacity.asInt() < 0) return Optional.empty();
        String number = NumberFormat.getIntegerInstance(locale).format(capacity.asInt());
        String name = match.path("name").asString();
        return Optional.of(vi ? "%s có sức chứa tối đa %s con.".formatted(name, number)
                : "%s can hold up to %s head of cattle.".formatted(name, number));
    }

    private static String withName(String question, String name) {
        var mention = Pattern.compile("(?<![\\p{L}\\p{N}_])" + Pattern.quote(Normalizer.normalize(name, Normalizer.Form.NFC))
                + "(?![\\p{L}\\p{N}_])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        var found = mention.matcher(Normalizer.normalize(question, Normalizer.Form.NFC));
        if (!found.find()) return "";
        String wording = found.replaceFirst("@");
        return Normalizer.normalize(wording, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT).replace('đ', 'd').strip().replaceAll("[.?!]+$", "")
                .strip().replaceAll("\\s+", " ");
    }
}
