package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.reporting.dto.HistoryDtos.Event;
import com.smartcattle.core_service.domain.reporting.repository.HistoryRepository;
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
        return repo.cow(farm, cattle).stream().map(r -> word(r, false)).toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Event> lot(UUID farm, UUID lot) {
        guard.authorize(farm, true);
        if (!repo.lotExists(farm, lot)) throw notFound();
        return repo.lot(farm, lot).stream().map(r -> word(r, true)).toList();
    }

    private static Event word(Row r, boolean lot) {
        String code = r.code();
        String title, detail = null;
        switch (r.kind()) {
            case "INTAKE" -> { title = "Nhập trại · " + num(r.n1(), 1) + " kg"; detail = join(r.n2() == null ? null : "giá mua " + money(r.n2()) + "đ", r.t1()); }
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
        return new Event(r.kind(), r.at(), title, detail, r.by(), r.cattle(), code);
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
