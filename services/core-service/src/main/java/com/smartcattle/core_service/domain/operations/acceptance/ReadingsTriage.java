package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.healthcase.HealthSigns.Sign;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether a worker's readings of a cow are urgent (design: khẩn cấp và điểm nhân viên, mục 4.2). One strong signal, or
 * two weak ones, make them urgent. Strong: a fever, the AI sure of LSD on a photo, a serious sign (one that pulls a cow
 * out, or worth two points). Weak: a warm temperature, the AI unsure of LSD, a light sign, signs typed by hand (once),
 * a weight drop past the threshold since the last weigh-in. The AI's confidence only sorts photos; it is not a
 * probability of disease. Of a pile of photos the worst one speaks: the surest LSD.
 */
@Component
public class ReadingsTriage {
    private final BigDecimal fever, warm, aiSure, weightDropKg;

    public ReadingsTriage(@Value("${app.readings.fever:39.5}") BigDecimal fever,
                          @Value("${app.readings.warm:39.2}") BigDecimal warm,
                          @Value("${app.readings.ai-sure-percent:80}") BigDecimal aiSure,
                          @Value("${app.readings.weight-drop-kg:10}") BigDecimal weightDropKg) {
        this.fever = fever;
        this.warm = warm;
        this.aiSure = aiSure;
        this.weightDropKg = weightDropKg;
    }

    /** One photo the AI read: its label and confidence (0–100). */
    public record Scan(String label, BigDecimal confidence) {}

    /** key: FEVER, WARM, AI, SIGN, OTHER_SIGN, WEIGHT_DROP; strength: STRONG or WEAK; value: what was seen. */
    public record Signal(String key, String strength, String value) {}

    public record Result(boolean urgent, List<Signal> signals) {}

    public Result triage(BigDecimal temperature, BigDecimal weightKg, BigDecimal weightBefore, List<String> signs,
                         int typedSigns, List<Scan> scans, Function<String, Sign> lookup) {
        var out = new ArrayList<Signal>();
        if (temperature != null) {
            if (temperature.compareTo(fever) >= 0) out.add(strong("FEVER", plain(temperature)));
            else if (temperature.compareTo(warm) >= 0) out.add(weak("WARM", plain(temperature)));
        }
        scans.stream().filter(s -> "LSD".equals(s.label()))
                .max(Comparator.comparing(Scan::confidence))
                .ifPresent(s -> {
                    String pct = s.confidence().setScale(0, RoundingMode.HALF_UP).toPlainString();
                    out.add(s.confidence().compareTo(aiSure) >= 0 ? strong("AI", pct) : weak("AI", pct));
                });
        for (String code : signs) {
            Sign sign = lookup.apply(code);
            if (sign == null) continue;
            out.add(sign.urgent() || sign.points() >= 2 ? strong("SIGN", code) : weak("SIGN", code));
        }
        if (typedSigns > 0) out.add(weak("OTHER_SIGN", String.valueOf(typedSigns)));
        if (weightKg != null && weightBefore != null && weightBefore.subtract(weightKg).compareTo(weightDropKg) > 0)
            out.add(weak("WEIGHT_DROP", plain(weightBefore.subtract(weightKg))));
        long weakCount = out.stream().filter(s -> s.strength().equals("WEAK")).count();
        boolean urgent = out.stream().anyMatch(s -> s.strength().equals("STRONG")) || weakCount >= 2;
        return new Result(urgent, List.copyOf(out));
    }

    private static Signal strong(String key, String value) { return new Signal(key, "STRONG", value); }

    private static Signal weak(String key, String value) { return new Signal(key, "WEAK", value); }

    private static String plain(BigDecimal v) { return v.stripTrailingZeros().toPlainString(); }
}
