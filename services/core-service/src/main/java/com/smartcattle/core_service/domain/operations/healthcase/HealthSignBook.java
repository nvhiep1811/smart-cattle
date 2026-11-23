package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSigns.Sign;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSigns.Triage;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The signs a farm picks from: the built-in list, then those the owner added (a sign a worker typed at an intake, put on
 * the list). An added sign counts one point, or pulls the cow out like the built-in contagious ones when it spreads.
 */
@Component
@RequiredArgsConstructor
public class HealthSignBook {
    private final JdbcTemplate jdbc;
    private final FarmCommandGuard guard;

    /** A sign put on the farm's list; from an intake, the cows it was typed for there take the new sign instead. */
    public record AddRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 60) String label,
            boolean contagious, UUID intakeTaskId) { }

    @Transactional(readOnly = true)
    public List<Sign> all(UUID farm) {
        guard.authorize(farm, false);
        var out = new ArrayList<>(HealthSigns.SIGNS);
        out.addAll(own(farm));
        return out;
    }

    public Function<String, Sign> lookup(UUID farm) {
        Map<String, Sign> own = own(farm).stream().collect(Collectors.toMap(Sign::code, s -> s));
        return code -> {
            Sign built = HealthSigns.builtIn(code);
            return built != null ? built : own.get(code);
        };
    }

    public Triage triage(UUID farm, List<String> codes, BigDecimal temperature) {
        return HealthSigns.triage(codes, temperature, lookup(farm));
    }

    public String labels(UUID farm, List<String> codes) { return HealthSigns.labels(codes, lookup(farm)); }

    /** Owner: the sign, or the one already on the list with the same words. */
    @Transactional
    public Sign add(UUID farm, AddRequest r) {
        UUID actor = guard.lock(farm, true);
        String label = r.label().strip().replaceAll("\\s+", " ");
        String key = label.toLowerCase(Locale.ROOT);
        Sign sign = HealthSigns.SIGNS.stream().filter(s -> s.label().toLowerCase(Locale.ROOT).equals(key)).findFirst()
                .or(() -> own(farm).stream().filter(s -> s.label().toLowerCase(Locale.ROOT).equals(key)).findFirst())
                .orElseGet(() -> {
                    String code = "F_" + HexFormat.of().withUpperCase().toHexDigits(ThreadLocalRandom.current().nextInt());
                    jdbc.update("INSERT INTO farm_health_signs(id,farm_id,code,label,contagious,created_by) VALUES (?,?,?,?,?,?)",
                            UUID.randomUUID(), farm, code, label, r.contagious(), actor);
                    return sign(code, label, r.contagious());
                });
        if (r.intakeTaskId() != null) {
            int changed = jdbc.update("""
                    UPDATE intake_order_lines l SET
                        signs = CASE WHEN jsonb_exists(l.signs, ?) THEN l.signs ELSE l.signs || to_jsonb(?::text) END,
                        other_signs = (SELECT coalesce(jsonb_agg(x), '[]'::jsonb) FROM jsonb_array_elements_text(l.other_signs) x
                            WHERE lower(x) <> ?)
                    FROM intake_orders o
                    WHERE o.id=l.order_id AND l.farm_id=? AND o.work_task_id=? AND l.cattle_id IS NULL
                      AND EXISTS (SELECT 1 FROM jsonb_array_elements_text(l.other_signs) x WHERE lower(x) = ?)
                    """, sign.code(), sign.code(), key, farm, r.intakeTaskId(), key);
            if (changed == 0) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "No cow of that intake shows this sign");
        }
        return sign;
    }

    private List<Sign> own(UUID farm) {
        return jdbc.query("SELECT code, label, contagious FROM farm_health_signs WHERE farm_id=? ORDER BY created_at, code",
                (r, n) -> sign(r.getString("code"), r.getString("label"), r.getBoolean("contagious")), farm);
    }

    private static Sign sign(String code, String label, boolean contagious) {
        return new Sign(code, label, contagious ? 3 : 1, contagious, contagious);
    }
}
