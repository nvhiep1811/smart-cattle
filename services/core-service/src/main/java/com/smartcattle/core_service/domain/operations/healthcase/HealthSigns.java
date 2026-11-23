package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The signs a worker picks when reporting a cow (one list for the field app and the server) and how a report is
 * triaged (design: luồng làm việc, mục 10, lớp 1; like the DART scoring of large feedlots). A contagious sign, lying
 * down, 40 °C or more, or 3 points pulls the cow out now (the reporter may separate it at once); 2 points or 39.5–39.9 °C
 * is watched; the rest is noted. The level decides how soon the owner must decide.
 */
public final class HealthSigns {
    private HealthSigns() {}

    static final BigDecimal FEVER = new BigDecimal("39.5"), HIGH_FEVER = new BigDecimal("40.0");

    /** A sign: its points, whether it spreads to other cattle, whether it alone pulls the cow out. */
    public record Sign(String code, String label, int points, boolean contagious, boolean urgent) {}

    /** level: PULL, WATCH or NOTE; severity the matching MILD / MODERATE / SEVERE of a health record. */
    public record Triage(String level, String severity, int points, boolean contagious) {}

    public static final List<Sign> SIGNS = List.of(
            new Sign("DULL", "Ủ rũ, đứng một chỗ", 1, false, false),
            new Sign("EAT_LESS", "Ăn giảm", 1, false, false),
            new Sign("NOT_EATING", "Bỏ ăn", 2, false, false),
            new Sign("COUGH", "Ho, chảy nước mũi", 1, false, false),
            new Sign("HARD_BREATHING", "Thở gấp, thở há miệng", 2, false, false),
            new Sign("DIARRHEA", "Tiêu chảy", 1, false, false),
            new Sign("LAME", "Què, sưng khớp", 1, false, false),
            new Sign("BLOAT", "Chướng bụng", 2, false, false),
            new Sign("DOWN", "Nằm không dậy", 3, false, true),
            new Sign("SKIN_NODULES", "Nốt, cục trên da", 3, true, true),
            new Sign("MOUTH_SORES", "Chảy dãi, loét miệng", 3, true, true),
            new Sign("HOOF_SORES", "Loét móng, kẽ móng", 3, true, true));

    private static final Map<String, Sign> BY_CODE = new LinkedHashMap<>();
    static {
        SIGNS.forEach(s -> BY_CODE.put(s.code(), s));
    }

    public static Triage triage(List<String> codes, BigDecimal temperature) { return triage(codes, temperature, BY_CODE::get); }

    /** The triage with a farm's own signs too (looked up after the built-in ones). */
    public static Triage triage(List<String> codes, BigDecimal temperature, java.util.function.Function<String, Sign> lookup) {
        int points = 0;
        boolean contagious = false, urgent = false;
        for (String code : codes) {
            Sign s = lookup.apply(code);
            if (s == null) throw new AppException(ErrorCode.INVALID_INPUT, "Unknown sign " + code);
            points += s.points();
            contagious |= s.contagious();
            urgent |= s.urgent();
        }
        boolean high = temperature != null && temperature.compareTo(HIGH_FEVER) >= 0;
        boolean fever = temperature != null && temperature.compareTo(FEVER) >= 0 && !high;
        if (fever) points++;
        String level = urgent || high || points >= 3 ? "PULL" : points >= 2 || fever ? "WATCH" : "NOTE";
        String severity = switch (level) {
            case "PULL" -> "SEVERE";
            case "WATCH" -> "MODERATE";
            default -> "MILD";
        };
        return new Triage(level, severity, points, contagious);
    }

    /** The signs' words, for the record's symptoms line. */
    public static String labels(List<String> codes) { return labels(codes, BY_CODE::get); }

    public static String labels(List<String> codes, java.util.function.Function<String, Sign> lookup) {
        return String.join(", ", codes.stream().map(c -> {
            Sign s = lookup.apply(c);
            return s == null ? c : s.label();
        }).toList());
    }

    /** A built-in sign by its code, else null. */
    public static Sign builtIn(String code) { return BY_CODE.get(code); }
}
