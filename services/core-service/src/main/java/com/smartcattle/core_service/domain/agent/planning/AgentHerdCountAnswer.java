package com.smartcattle.core_service.domain.agent.planning;

import java.text.Normalizer;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** Answers narrow, named-group snapshot questions from a single row of an authorized herd report. */
final class AgentHerdCountAnswer {
    private static final Pattern CURRENT_COUNT = Pattern.compile(
            "(?:(?:dan )?bo (?:o |thuoc )?|o )?@ (?:hien tai |hien |dang )?(?:co |nuoi |dang nuoi )?"
                    + "(?:bao nhieu|may) (?:con(?: bo)?|bo)"
                    + "|bo (?:dang )?co mat o @ (?:thi )?(?:dem duoc )?(?:bao nhieu|may) con(?: bo)?"
                    + "|how many (?:cattle|cows) are (?:currently )?(?:in|at) @");
    private static final Pattern GROUP_FOLLOWUP = Pattern.compile(
            "(?:the |vay )?con @(?: thi sao)?|@ thi sao|(?:what|how) about @");

    private AgentHerdCountAnswer() {}

    static Optional<String> answer(String question, JsonNode result, Locale locale) {
        String language = locale.getLanguage();
        if (!("vi".equals(language) || "en".equals(language)) || question == null) return Optional.empty();
        String text = Normalizer.normalize(question.strip(), Normalizer.Form.NFC);
        Group match = null;
        for (String dimension : List.of("byBarn", "byProductionBatch")) {
            for (JsonNode row : result.path(dimension)) {
                String name = row.path("name").asString().strip();
                JsonNode count = row.path("cattleCount");
                if (name.isEmpty() || row.path("unassigned").asBoolean()
                        || !count.isIntegralNumber() || !count.canConvertToLong() || count.asLong() < 0) continue;
                var mention = Pattern.compile("(?<![\\p{L}\\p{N}_])"
                                + Pattern.quote(Normalizer.normalize(name, Normalizer.Form.NFC)) + "(?![\\p{L}\\p{N}_])",
                        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
                if (!mention.find()) continue;
                String wording = Normalizer.normalize(mention.replaceFirst("@"), Normalizer.Form.NFD)
                        .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replace('đ', 'd')
                        .replaceAll("[.?!]+$", "").strip().replaceAll("\\s+", " ");
                if (!CURRENT_COUNT.matcher(wording).matches() && !GROUP_FOLLOWUP.matcher(wording).matches()) continue;
                if (match != null) return Optional.empty();
                match = new Group(name, count.asLong());
            }
        }
        if (match == null) return Optional.empty();
        String number = NumberFormat.getIntegerInstance(locale).format(match.count());
        return Optional.of("vi".equals(language) ? "%s hiện có %s con bò.".formatted(match.name(), number)
                : "%s currently has %s head of cattle.".formatted(match.name(), number));
    }

    private record Group(String name, long count) {}
}
