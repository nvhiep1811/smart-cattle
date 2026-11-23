package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.reporting.dto.HistoryDtos.Event;
import com.smartcattle.core_service.domain.reporting.repository.HistoryRepository;
import com.smartcattle.core_service.domain.reporting.repository.HistoryRepository.Came;
import com.smartcattle.core_service.domain.reporting.repository.HistoryRepository.Check;
import com.smartcattle.core_service.domain.reporting.repository.HistoryRepository.Row;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hồ sơ đàn bò: a cow's history (every weighing, temperature, report, decision, treatment, vaccine, move, its lots,
 * sale or exit, with who recorded it) and a lot's (its cows coming in, weighing days, reports, decisions, vaccines,
 * moves, sales and exits), newest first, each line worded for the owner.
 */
@Service
@RequiredArgsConstructor
public class HistoryService {
    private static final Map<String, String> DECISION = Map.ofEntries(Map.entry("WATCH", "Chủ trại cho theo dõi"),
            Map.entry("TREAT", "Chuyển sang xử lý"), Map.entry("REVIEW", "Hết điều trị, chờ đánh giá"), Map.entry("RECOVERED", "Đóng ca: khỏi"),
            Map.entry("NOT_SICK", "Đóng ca: không bệnh"), Map.entry("CULLED", "Đóng ca: tiêu huỷ"), Map.entry("DIED", "Đóng ca: chết"),
            Map.entry("REOPENED", "Mở lại ca · tái phát"), Map.entry("SEPARATED", "Tách khỏi đàn"), Map.entry("RETURN", "Giao đưa về chuồng"),
            Map.entry("RETURNED", "Đã về chuồng"), Map.entry("DIAGNOSIS", "Chẩn đoán"));
    private static final Map<String, String> SEVERITY = Map.of("SEVERE", "nặng", "MODERATE", "vừa", "MILD", "nhẹ");

    private final FarmCommandGuard guard;
    private final HistoryRepository repo;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Event> cow(UUID farm, UUID cattle) {
        guard.authorize(farm, true);
        if (!repo.cattleExists(farm, cattle)) throw notFound();
        var lines = java.util.stream.Stream.concat(repo.cow(farm, cattle).stream().map(r -> word(r, false)),
                repo.cowIntake(farm, cattle).stream().map(HistoryService::word));
        return merge(lines, repo.cowChecks(farm, cattle), false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Event> lot(UUID farm, UUID lot) {
        guard.authorize(farm, true);
        if (!repo.lotExists(farm, lot)) throw notFound();
        return merge(repo.lot(farm, lot).stream().map(r -> word(r, true)), repo.lotChecks(farm, lot), true);
    }

    /** The lines and the accepted checks, newest first, 500 at most. */
    private static List<Event> merge(java.util.stream.Stream<Event> lines, List<Check> checks, boolean lot) {
        return java.util.stream.Stream.concat(lines, checks.stream().map(c -> word(c, lot)))
                .sorted(java.util.Comparator.comparing(Event::at).reversed()).limit(500).toList();
    }

    /**
     * "Cập nhật thông số" as one line: temperature, weight, the condition (Khoẻ or the signs), the AI's surest read of the
     * skin, the note. Its photos are the work's (taskId).
     */
    private static Event word(Check c, boolean lot) {
        // As the record words it ("sốt", "không khoẻ", the signs), capitalised for the line.
        String condition = Boolean.TRUE.equals(c.healthy()) ? "Khoẻ"
                : c.seen() == null || c.seen().isBlank() ? null : Character.toUpperCase(c.seen().charAt(0)) + c.seen().substring(1);
        String skin = c.aiLabel() == null ? null
                : ("LSD".equals(c.aiLabel()) ? "AI nghi viêm da nổi cục " : "AI không thấy nốt ")
                        + c.aiConfidence().setScale(0, RoundingMode.HALF_UP).toPlainString() + "%";
        String detail = java.util.stream.Stream.of(c.temperature() == null ? null : num(c.temperature(), 1) + " °C",
                        c.weightKg() == null ? null : num(c.weightKg(), 1) + " kg", condition, skin, c.note())
                .filter(x -> x != null && !x.isBlank()).collect(java.util.stream.Collectors.joining(" · "));
        String title = (lot ? c.code() + " · " : "") + "Cập nhật thông số";
        return new Event("READINGS", c.at(), title, detail.isEmpty() ? null : detail, c.by(), c.cattle(), c.code(), c.task());
    }

    /**
     * The cow's intake as one line: "Nhập trại · <barn>", then its weight · temperature · condition · the lot it went
     * into · where it came from · what it cost; its photos are the intake's (taskId).
     */
    private static Event word(Came c) {
        String condition = Boolean.TRUE.equals(c.healthy()) ? "Khoẻ"
                : c.seen() == null || c.seen().isBlank() ? null : Character.toUpperCase(c.seen().charAt(0)) + c.seen().substring(1);
        String detail = java.util.stream.Stream.of(c.weightKg() == null ? null : num(c.weightKg(), 1) + " kg",
                        c.temperature() == null ? null : num(c.temperature(), 1) + " °C", condition,
                        c.lotName() == null ? null : "vào lô " + c.lotName(), c.source(),
                        c.price() == null ? null : "giá mua " + money(c.price()) + "đ")
                .filter(x -> x != null && !x.isBlank()).collect(java.util.stream.Collectors.joining(" · "));
        String title = "Nhập trại" + (c.barnName() == null ? "" : " · " + c.barnName());
        return new Event("INTAKE", c.at(), title, detail.isEmpty() ? null : detail, c.by(), c.cattle(), c.code(), c.task());
    }

    private static Event word(Row r, boolean lot) {
        String code = r.code();
        String title, detail = null;
        switch (r.kind()) {
            case "JOIN" -> { title = lot ? num(r.n1(), 0) + " con vào lô" : "Vào lô " + r.t1(); }
            case "LEAVE" -> { title = "Rời lô " + r.t1(); }
            case "WEIGH" -> {
                if (lot) title = "Cân " + num(r.n1(), 0) + " con · trung bình " + num(r.n2(), 1) + " kg";
                else { title = "Cân " + num(r.n1(), 1) + " kg"; detail = r.t1(); }
            }
            case "TEMP" -> { title = "Đo nhiệt " + num(r.n1(), 1) + " °C"; }
            case "REPORT" -> {
                title = "Báo bất thường" + (r.t2() == null ? "" : " · " + SEVERITY.getOrDefault(r.t2(), r.t2().toLowerCase(Locale.ROOT)));
                detail = join(r.t1(), r.n1() == null ? null : num(r.n1(), 1) + " °C");
            }
            case "CASE" -> { title = DECISION.getOrDefault(r.t1(), r.t1()); detail = r.t2(); }
            case "TREAT" -> { title = "Điều trị · " + r.t1(); detail = r.t2(); }
            case "VACCINE" -> { title = r.t1(); detail = r.t2(); }
            case "MOVE" -> { title = "Chuyển chuồng" + (r.t1() == null ? "" : " từ " + r.t1()); detail = r.t2() == null ? null : "tới " + r.t2(); }
            case "SALE" -> {
                if (lot) { title = "Bán " + num(r.n1(), 0) + " con · " + money(r.n2()) + "đ/kg"; detail = join("trung bình " + r.t2() + " kg", r.t1()); }
                else { title = "Bán · " + num(r.n1(), 1) + " kg × " + money(r.n2()) + "đ/kg"; detail = r.t1(); }
            }
            case "EXIT" -> { title = "Xuất loại · " + r.t1(); detail = r.t2(); }
            default -> title = r.kind();
        }
        if (lot && code != null) title = code + " · " + title;
        return new Event(r.kind(), r.at(), title, detail, r.by(), r.cattle(), code, null);
    }

    private static String join(String a, String b) {
        if (a == null || a.isBlank()) return b;
        return b == null || b.isBlank() ? a : a + " · " + b;
    }

    private static String num(BigDecimal v, int digits) {
        if (v == null) return "—";
        var f = new DecimalFormat(digits == 0 ? "#,##0" : "#,##0.#", DecimalFormatSymbols.getInstance(Locale.of("vi", "VN")));
        return f.format(v.setScale(digits, RoundingMode.HALF_UP));
    }

    private static String money(BigDecimal v) {
        return v == null ? "—" : new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.of("vi", "VN"))).format(v);
    }

    private static AppException notFound() {
        return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }
}
