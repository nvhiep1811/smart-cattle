package com.smartcattle.core_service.domain.reporting.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSignBook;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSigns;
import com.smartcattle.core_service.domain.reporting.dto.BarnSlotDtos.WaitingReadings;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Two things a cow's readouts show at once (design: khẩn cấp và điểm nhân viên, mục 2). Isolation is the cow's, not
 * its barn's: MOVED while its case is open and it stands where it was taken, IN_PLACE when kept apart where it stood,
 * BARN in an isolation barn. Waiting: the latest "Cập nhật thông số" of the cow the owner has not decided yet, whatever
 * it says. What it saw is the cow's state, whole, until the owner accepts or refuses it (waiting): held names the
 * readouts it holds and pending those it says are not well (TEMPERATURE, WEIGHT, SKIN, SIGNS), for the screens to
 * blink, red where not well, until then.
 */
@Repository
@RequiredArgsConstructor
public class CowWatchRepository {
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};
    private static final TypeReference<List<Map<String, String>>> SIGNALS = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final HealthSignBook signs;

    public record Watch(String isolation, List<String> pending, List<String> held, WaitingReadings waiting) {
        public static final Watch NONE = new Watch(null, List.of(), List.of(), null);
    }

    private static final List<String> ORDER = List.of("TEMPERATURE", "WEIGHT", "SKIN", "SIGNS");

    /** The signals the server saw, as the readouts they touch. */
    private static String readout(String signal) {
        return switch (signal) {
            case "FEVER", "WARM" -> "TEMPERATURE";
            case "WEIGHT_DROP" -> "WEIGHT";
            case "AI" -> "SKIN";
            default -> "SIGNS";
        };
    }

    private static final String ISOLATION = """
            CASE WHEN hc.separated_to IS NOT NULL AND hc.separated_to = c.barn_id THEN 'MOVED'
                 WHEN b.purpose = 'ISOLATION' THEN 'BARN'
                 WHEN hc.separated_in_place THEN 'IN_PLACE' END
            """;

    private static final String CASE = """
            LEFT JOIN barns b ON b.farm_id = c.farm_id AND b.id = c.barn_id
            LEFT JOIN LATERAL (SELECT h.separated_to, h.separated_in_place FROM health_cases h
                               WHERE h.farm_id = c.farm_id AND h.cattle_id = c.id AND h.closed_at IS NULL
                               ORDER BY h.opened_at DESC LIMIT 1) hc ON true
            """;

    /** Every active cow of a barn. */
    public Map<UUID, Watch> barn(UUID farm, UUID barn) {
        return join(isolation("c.barn_id = ? AND c.status = 'ACTIVE' AND c.deleted_at IS NULL", farm, barn),
                waiting("r.cattle_id IN (SELECT id FROM cattle WHERE farm_id = r.farm_id AND barn_id = ?)", farm, barn));
    }

    public Watch cow(UUID farm, UUID cattle) {
        return join(isolation("c.id = ?", farm, cattle), waiting("r.cattle_id = ?", farm, cattle))
                .getOrDefault(cattle, Watch.NONE);
    }

    private Map<UUID, String> isolation(String which, UUID farm, UUID key) {
        Map<UUID, String> out = new HashMap<>();
        jdbc.query("SELECT c.id, " + ISOLATION + " AS isolation FROM cattle c " + CASE + " WHERE c.farm_id = ? AND " + which,
                r -> { out.put(r.getObject("id", UUID.class), r.getString("isolation")); }, farm, key);
        return out;
    }

    /** One cow's latest undecided readings: the readouts they hold, those they say are not well, and what they saw. */
    private record Waiting(Set<String> held, Set<String> touched, WaitingReadings latest) {}

    private Map<UUID, Waiting> waiting(String which, UUID farm, UUID key) {
        Function<String, HealthSigns.Sign> lookup = signs.lookup(farm);
        Map<UUID, Waiting> out = new HashMap<>();
        jdbc.query("""
                SELECT r.cattle_id, r.work_task_id, r.measured_at, r.temperature, r.weight_kg, r.healthy, r.signs,
                       r.other_signs, r.signals, d.id AS scan_id, d.predicted_label, d.confidence
                FROM work_task_readings r
                LEFT JOIN LATERAL (SELECT d.id, d.predicted_label, d.confidence FROM diagnosis_records d
                                   WHERE d.farm_id = r.farm_id AND d.work_task_id = r.work_task_id
                                   ORDER BY (d.predicted_label = 'LSD') DESC, d.confidence DESC LIMIT 1) d ON true
                WHERE r.farm_id = ? AND r.state = 'PENDING' AND
                """ + which + " ORDER BY r.measured_at DESC, r.updated_at DESC", r -> {
            UUID cow = r.getObject("cattle_id", UUID.class);
            // The latest is the cow's state; the ones before it wait in the owner's queue.
            if (!out.containsKey(cow)) out.put(cow, new Waiting(held(r), touched(r), latest(r, lookup)));
        }, farm, key);
        return out;
    }

    /** What the readings hold: a full check (V197, V203) holds every readout, the skin once its scans are in. */
    private Set<String> held(ResultSet r) throws SQLException {
        Set<String> out = new LinkedHashSet<>(ORDER);
        if (r.getObject("scan_id") == null) out.remove("SKIN");
        return out;
    }

    /** What the readings say is not well: the condition when not healthy, and the readouts the server's signals touch. */
    private Set<String> touched(ResultSet r) throws SQLException {
        Set<String> out = new LinkedHashSet<>();
        // Not healthy (V198: any sign of illness the server saw) is the condition not well, whatever the sign.
        if (!r.getBoolean("healthy")) out.add("SIGNS");
        read(r.getString("signals"), SIGNALS).forEach(s -> out.add(readout(s.get("key"))));
        return out;
    }

    private WaitingReadings latest(ResultSet r, Function<String, HealthSigns.Sign> lookup) throws SQLException {
        List<String> seen = new ArrayList<>();
        for (String code : read(r.getString("signs"), STRINGS)) {
            var sign = lookup.apply(code);
            seen.add(sign == null ? code : sign.label());
        }
        seen.addAll(read(r.getString("other_signs"), STRINGS));
        return new WaitingReadings(r.getObject("work_task_id", UUID.class), r.getObject("measured_at", LocalDateTime.class),
                r.getBigDecimal("temperature"), r.getBigDecimal("weight_kg"), r.getBoolean("healthy"),
                seen.isEmpty() ? null : String.join(", ", seen),
                r.getObject("scan_id", UUID.class), r.getString("predicted_label"), r.getBigDecimal("confidence"));
    }

    private <T> List<T> read(String text, TypeReference<List<T>> type) {
        if (text == null || text.isBlank()) return List.of();
        try {
            return json.readValue(text, type);
        } catch (Exception e) {
            return List.of();
        }
    }

    private static List<String> ordered(Set<String> readouts) {
        List<String> out = new ArrayList<>(ORDER);
        out.retainAll(readouts);
        return List.copyOf(out);
    }

    private static Map<UUID, Watch> join(Map<UUID, String> isolation, Map<UUID, Waiting> waiting) {
        Map<UUID, Watch> out = new HashMap<>();
        isolation.forEach((id, mode) -> {
            Waiting w = waiting.get(id);
            out.put(id, new Watch(mode, ordered(w == null ? Set.of() : w.touched()), ordered(w == null ? Set.of() : w.held()),
                    w == null ? null : w.latest()));
        });
        return out;
    }
}
