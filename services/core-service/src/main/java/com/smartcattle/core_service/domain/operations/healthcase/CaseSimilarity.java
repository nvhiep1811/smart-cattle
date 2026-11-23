package com.smartcattle.core_service.domain.operations.healthcase;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * "Giống ca cũ" (design: DiseaseLog v190). The workers' free-text symptoms are read into families, each with a weight
 * (skin nodules, lameness, bloating, mouth sores 2; breathing, diarrhoea 1.5; swollen nodes 1.2; fever 0.6; eating less
 * 0.5). Two cases match when they share a family: 0.6 × the weighted overlap of their families, plus the time of year
 * (within 14 days 0.25, 30 days 0.15, 60 days 0.05), plus the same barn 0.1 or else the same kind of barn 0.05. What
 * they share must weigh at least 1: a fever alone does not make two cases alike.
 * A reference for the owner, never a diagnosis.
 */
final class CaseSimilarity {
    private CaseSimilarity() {}

    static final BigDecimal FEVER_AT = new BigDecimal("39.5");
    /** What two cases must share at least: one telling sign, or fever with eating less; a fever alone is too common. */
    static final double SHARED_AT_LEAST = 1.0;

    enum Family {
        FEVER("sốt", 0.6, "sốt"),
        APPETITE("ăn giảm", 0.5, "bỏ ăn", "ăn chậm", "ăn kém", "kém ăn", "ăn ít", "giảm ăn", "biếng ăn"),
        RESPIRATORY("hô hấp", 1.5, "ho", "thở", "nước mũi", "khò khè", "viêm phổi", "hắt hơi"),
        DIARRHEA("tiêu chảy", 1.5, "tiêu chảy", "phân lỏng", "mất nước"),
        SKIN("nốt da", 2, "nốt", "nổi cục", "viêm da", "u da"),
        LAME("què", 2, "què", "khập khiễng", "sưng khớp", "đau chân"),
        BLOAT("chướng bụng", 2, "chướng", "đầy hơi"),
        LYMPH("sưng hạch", 1.2, "hạch"),
        MOUTH("loét miệng", 2, "loét miệng", "chảy dãi", "rộp miệng");

        final String label;
        final double weight;
        final List<Pattern> words;

        Family(String label, double weight, String... words) {
            this.label = label;
            this.weight = weight;
            // Whole words only: "ho" is a cough, not the end of "cho".
            this.words = java.util.Arrays.stream(words)
                    .map(w -> Pattern.compile("(?<!\\p{L})" + Pattern.quote(w) + "(?!\\p{L})")).toList();
        }
    }

    /** What is compared of a case. */
    record Features(UUID id, LocalDateTime openedAt, UUID barn, String barnType, Set<Family> families) {
        static Features of(UUID id, LocalDateTime openedAt, UUID barn, String barnType, String symptoms, BigDecimal temperature) {
            return new Features(id, openedAt, barn, barnType, familiesOf(symptoms, temperature));
        }
    }

    record Match(double score, List<String> reasons) {
        int percent() {
            return (int) Math.round(Math.min(1, score) * 100);
        }
    }

    /** The families in a case's symptoms; a temperature from 39.5 °C is a fever even when nobody wrote it. */
    static Set<String> families(String symptoms, BigDecimal temperature) {
        return familiesOf(symptoms, temperature).stream().map(Enum::name).collect(Collectors.toSet());
    }

    private static Set<Family> familiesOf(String symptoms, BigDecimal temperature) {
        Set<Family> found = EnumSet.noneOf(Family.class);
        String text = symptoms == null ? "" : symptoms.toLowerCase(Locale.forLanguageTag("vi"));
        for (Family f : Family.values())
            if (f.words.stream().anyMatch(p -> p.matcher(text).find())) found.add(f);
        if (temperature != null && temperature.compareTo(FEVER_AT) >= 0) found.add(Family.FEVER);
        return found;
    }

    /** How much an older case looks like this one, and why; nothing when they share no symptom family. */
    static Optional<Match> match(Features now, Features old) {
        Set<Family> shared = EnumSet.noneOf(Family.class);
        shared.addAll(now.families());
        shared.retainAll(old.families());
        if (weight(shared) < SHARED_AT_LEAST) return Optional.empty();
        Set<Family> all = EnumSet.noneOf(Family.class);
        all.addAll(now.families());
        all.addAll(old.families());

        var reasons = new ArrayList<String>();
        reasons.add("Cùng triệu chứng: " + shared.stream().map(f -> f.label).collect(Collectors.joining(", ")));
        double score = 0.6 * weight(shared) / weight(all);

        boolean sameYear = now.openedAt().getYear() == old.openedAt().getYear();
        long apart = sameYear
                ? Math.abs(ChronoUnit.DAYS.between(old.openedAt().toLocalDate(), now.openedAt().toLocalDate()))
                : yearDayApart(now.openedAt(), old.openedAt());
        double season = apart <= 14 ? 0.25 : apart <= 30 ? 0.15 : apart <= 60 ? 0.05 : 0;
        if (season > 0) {
            score += season;
            reasons.add(!sameYear ? "Cùng kỳ năm " + old.openedAt().getYear()
                    : apart <= 14 ? "Cùng đợt, cách " + apart + " ngày" : "Trước đó " + apart + " ngày");
        }
        if (now.barn() != null && now.barn().equals(old.barn())) {
            score += 0.1;
            reasons.add("Cùng chuồng");
        } else if (now.barnType() != null && now.barnType().equals(old.barnType())) {
            score += 0.05;
            reasons.add("Cùng loại chuồng");
        }
        return Optional.of(new Match(score, reasons));
    }

    private static double weight(Set<Family> families) {
        return families.stream().mapToDouble(f -> f.weight).sum();
    }

    /** Days between two dates' places in the year, across new year (25 Dec and 5 Jan are 11 days apart). */
    private static long yearDayApart(LocalDateTime a, LocalDateTime b) {
        long d = Math.abs(a.getDayOfYear() - b.getDayOfYear());
        return Math.min(d, 365 - d);
    }
}
