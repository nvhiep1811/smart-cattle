package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.reporting.api.ScopedHerdCounts;
import com.smartcattle.core_service.domain.reporting.api.ScopedHerdCounts.Group;
import java.text.Normalizer;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
final class AgentScopedHerdRead {
    private static final Pattern DIMENSION = Pattern.compile("\\b(chuong|barn|lo|lot|(?:production )?batch)\\b");
    private static final Pattern HEADCOUNT = Pattern.compile(
            "\\b(?:(?:bao nhieu|may) (?:con|bo)|so (?:luong )?(?:con|bo)|dem (?:dan |con )?bo"
                    + "|how many (?:head|cattle|cows|animals)|number of (?:cattle|cows)|headcount|cattle count)\\b");
    private static final Pattern OTHER_MEASURE = Pattern.compile(
            "\\b(?:suc chua|toi da|capacity|can nang|weight|da ban|sold|exited|da xuat|hom qua|yesterday)\\b");
    // Folding accents makes Cỏ, Đặng and Hiền indistinguishable from common query words.
    // Require a predicate, not just a single ambiguous syllable, to end a name.
    private static final Pattern AFTER_NAME = Pattern.compile(
            "\\b(?:hien tai|hien(?= (?:co|dang) )|co(?= (?:bao nhieu|may|tat ca|tong cong) )|"
                    + "nuoi|con bao nhieu|con may|bao nhieu|may con|thi sao|"
                    + "dang nuoi|la bao nhieu|chi tra loi|dung cong|right now|currently|today|only|now|please)\\b");

    private final ScopedHerdCounts counts;

    Optional<AgentTurn> resolve(UUID farmId, String prompt, List<String> history, Locale locale) {
        String text = normalize(prompt);
        var dimension = DIMENSION.matcher(text);
        if (!dimension.find()) return Optional.empty();
        String before = text.substring(0, dimension.start()).strip();
        String after = text.substring(dimension.end()).strip();
        if ((before.matches(".*\\b(?:theo(?: tung)?|by|per|moi|tung|each)") && after.isEmpty())
                || (before.matches("which|what") && after.matches("has the (?:most|fewest) (?:cattle|cows|animals)"))
                || (before.isEmpty() && after.matches("nao (?:co |nuoi )?(?:nhieu|it) (?:con |con bo |bo )nhat"))) {
            return Optional.empty();
        }
        String scope = dimension.group();
        boolean barn = scope.matches("chuong|barn");
        boolean vi = "vi".equals(locale.getLanguage());
        String name = AFTER_NAME.split(after, 2)[0].strip();
        boolean followUp = isFollowUp(before, text);
        boolean counting = HEADCOUNT.matcher(text).find() || (followUp && followsCount(history));
        if (!counting || OTHER_MEASURE.matcher(text).find() || name.isBlank() || name.matches("do|nay|kia")) {
            return Optional.of(clarify(vi, null));
        }
        // Only an explicit restriction such as "chỉ trả lời cho lô đó" refers back to the first group.
        while (dimension.find()) {
            if (!scope.equals(dimension.group())
                    || !text.substring(0, dimension.start()).matches(".*\\b(?:chi|rieng) (?:tra loi )?(?:cho )?")
                    || !text.substring(dimension.end()).matches(" do(?: .*)?")) {
                return Optional.of(clarify(vi, null));
            }
        }
        var groups = counts.matching(farmId, name);
        var exact = groups.stream().filter(group -> group.barn() == barn)
                .filter(group -> {
                    String candidate = label(group);
                    if (candidate.equals(name)) return true;
                    // "A Hiền có ..." also parses as "A hiện có ...". Never prefer A when both fit.
                    return candidate.startsWith(name + " ") && after.startsWith(candidate + " ")
                            && AFTER_NAME.matcher(after.substring(candidate.length() + 1)).lookingAt();
                }).toList();
        if (exact.size() == 1) return Optional.of(answer(exact.getFirst(), locale));
        return Optional.of(clarify(vi, groups.size() == 1 ? groups.getFirst() : null));
    }

    private static boolean followsCount(List<String> history) {
        for (String previous : history.reversed()) {
            String text = normalize(previous);
            if (OTHER_MEASURE.matcher(text).find()) return false;
            if (HEADCOUNT.matcher(text).find()) return true;
            var dimension = DIMENSION.matcher(text);
            if (!dimension.find() || !isFollowUp(text.substring(0, dimension.start()).strip(), text)) return false;
        }
        return false;
    }

    private static boolean isFollowUp(String before, String text) {
        return before.matches("(?:the |vay )?con|(?:what|how) about") || text.endsWith(" thi sao");
    }

    private static String label(Group group) {
        return normalize(group.name()).replaceFirst(group.barn() ? "^(?:barn|chuong) " : "^(?:lo|lot|(?:production )?batch) ", "");
    }

    private static String normalize(String value) {
        String folded = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("(?<=\\p{IsLatin})\\p{M}+", "");
        return Normalizer.normalize(folded, Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT).replace('đ', 'd').replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    private static AgentTurn answer(Group group, Locale locale) {
        String count = NumberFormat.getIntegerInstance(locale).format(group.cattleCount());
        String text = "vi".equals(locale.getLanguage())
                ? "%s hiện có %s con bò.".formatted(group.name(), count)
                : "%s currently has %s head of cattle.".formatted(group.name(), count);
        var row = Map.of("id", group.id(), "name", group.name(), "unassigned", false, "cattleCount", group.cattleCount());
        // Both arrays are mandatory in the herd projection, including on replay.
        var data = Map.of("byBarn", group.barn() ? List.of(row) : List.of(),
                "byProductionBatch", group.barn() ? List.of() : List.of(row));
        return new AgentTurn(ReplyKind.READ, "herd.report", text, data, List.of(), null,
                locale.getLanguage(), AgentReadPresentation.COMPOSED_VERSION);
    }

    private static AgentTurn clarify(boolean vi, Group suggestion) {
        String question = vi ? "Bạn muốn đếm bò ở lô hoặc chuồng nào? Vui lòng ghi rõ tên đầy đủ."
                : "Which lot or barn should I count? Please provide its full name.";
        if (suggestion != null) {
            question = vi ? "Bạn muốn hỏi về %s “%s” phải không?".formatted(
                    suggestion.barn() ? "chuồng" : "lô", suggestion.name())
                    : "Did you mean the %s “%s”?".formatted(suggestion.barn() ? "barn" : "lot", suggestion.name());
        }
        return new AgentTurn(ReplyKind.CLARIFICATION, "herd.report", question, null, List.of(), null,
                vi ? "vi" : "en", null);
    }
}
