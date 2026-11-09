package com.smartcattle.core_service.domain.operations.acceptance;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The one task taxonomy of SmartCattle (owner portal and field app read it from GET /task-types): six groups, the
 * task types in them, the evidence each type needs to be accepted and how the owner reviews it. Evidence kinds:
 * cam ảnh, vid video, doc giấy tờ, num số đếm, kg cân, temp nhiệt độ, tag thẻ tai, ok xác nhận.
 */
public final class TaskTaxonomy {
    private TaskTaxonomy() {}

    public record Group(String key, String name, String color) {}
    public record Evidence(String kind, String label, boolean optional) {
        static Evidence of(String kind, String label) { return new Evidence(kind, label, false); }
        static Evidence maybe(String kind, String label) { return new Evidence(kind, label, true); }
    }
    /** reviewLevel: auto tự qua, light duyệt nhanh, verify đối soát, strict bắt buộc duyệt. target: what it is done to. */
    public record Type(String key, String group, String name, String target, String reviewLevel, List<Evidence> evidence) {}
    public record Catalog(List<Group> groups, List<Type> types, List<String> evidenceKinds, List<String> reviewLevels) {}

    public static final List<String> KINDS = List.of("cam", "vid", "doc", "num", "kg", "temp", "tag", "ok");
    public static final List<String> LEVELS = List.of("auto", "light", "verify", "strict");
    /** Evidence a worker types in; photos and videos arrive with file upload. */
    public static final Set<String> VALUE_KINDS = Set.of("doc", "num", "kg", "temp", "tag", "ok");

    private static Type t(String key, String group, String name, String target, String level, Evidence... evidence) {
        return new Type(key, group, name, target, level, List.of(evidence));
    }

    private static Evidence e(String kind, String label) { return Evidence.of(kind, label); }

    public static final Catalog CATALOG = new Catalog(
            List.of(new Group("life", "Vòng đời bò", "#dc2626"), new Group("vet", "Thú y", "#2563eb"),
                    new Group("stock", "Kho", "#a16207"), new Group("care", "Chăm sóc", "#0f766e"),
                    new Group("measure", "Đo đếm", "#7c3aed"), new Group("site", "Cơ sở & việc lẻ", "#64748b")),
            List.of(
                    t("intake", "life", "Nhận bò", "Lô mới", "strict", e("kg", "Cân"), e("tag", "Thẻ tai"), e("doc", "Chứng từ"), e("cam", "Ảnh")),
                    t("move", "life", "Chuyển chuồng", "Con", "auto", e("tag", "Thẻ tai")),
                    t("sell", "life", "Xuất bán", "Con / lô", "strict", e("kg", "Phiếu cân"), e("doc", "Giá, người mua")),
                    t("dead", "life", "Bò chết", "Con", "strict", e("cam", "Ảnh"), e("doc", "Nguyên nhân")),
                    t("cull", "life", "Tiêu huỷ", "Con", "strict", e("doc", "Biên bản thú y"), e("cam", "Ảnh, vị trí")),
                    t("vacc", "vet", "Tiêm phòng", "Lô / con", "verify", e("tag", "Thẻ tai"), e("doc", "Số lô thuốc"), e("vid", "Video")),
                    t("deworm", "vet", "Tẩy giun, thuốc định kỳ", "Lô / con", "verify", e("tag", "Thẻ tai"), e("doc", "Liều")),
                    t("exam", "vet", "Khám bệnh", "Con", "light", e("doc", "Triệu chứng"), e("cam", "Ảnh")),
                    t("treat", "vet", "Điều trị", "Con", "auto", e("doc", "Thuốc, liều")),
                    t("iso", "vet", "Cách ly, tái nhập", "Con", "auto", e("tag", "Thẻ tai")),
                    t("stockin", "stock", "Nhập kho", "Mặt hàng", "light", e("num", "Số lượng"), e("doc", "Hoá đơn")),
                    t("stockcount", "stock", "Kiểm kho", "Kho", "light", e("num", "Số đếm")),
                    // Feeding as five steps: bags taken from the store, the trough before, bags poured, the trough after,
                    // and (optional, a reminder two hours on) what is left.
                    t("feed", "care", "Cho ăn", "Chuồng", "auto", e("num", "Nhận cám ở kho (bao)"), e("cam", "Ảnh máng trước khi đổ"),
                            e("num", "Số bao đã đổ"), e("cam", "Ảnh máng sau khi đổ"), Evidence.maybe("cam", "Ảnh máng thừa sau 2 giờ")),
                    t("water", "care", "Cho uống, máng nước", "Chuồng", "auto", e("ok", "Máng sạch, đủ nước")),
                    t("clean", "care", "Dọn chuồng", "Chuồng", "auto", e("cam", "Ảnh nền chuồng")),
                    t("groom", "care", "Tắm, chải, cắt móng", "Chuồng", "light", e("num", "Số con")),
                    t("temp", "measure", "Đo nhiệt", "Con", "auto", e("temp", "Nhiệt độ từng con"), Evidence.maybe("cam", "Ảnh con sốt cao nhất")),
                    t("weigh", "measure", "Cân định kỳ", "Con", "auto", e("kg", "Kg từng con")),
                    t("skin", "measure", "Quét da AI", "Con", "auto", e("cam", "Ảnh quét")),
                    t("headcount", "measure", "Kiểm đếm đàn", "Chuồng", "light", e("num", "Số đếm")),
                    t("repair", "site", "Sửa chữa", "Khu vực", "light", e("cam", "Ảnh trước, sau"), e("ok", "Đã thử, chạy bình thường")),
                    t("sanit", "site", "Vệ sinh, khử trùng", "Khu vực", "light", e("cam", "Ảnh")),
                    t("other", "site", "Việc khác", "Khu vực", "light", e("cam", "Ảnh"))),
            KINDS, LEVELS);

    private static final Map<String, Type> BY_KEY = CATALOG.types().stream().collect(Collectors.toMap(Type::key, Function.identity()));

    /** The catalog worded in a shipped language ("vi" source, "en"); keys are the same in every language. */
    public static Catalog catalog(String language) {
        return "en".equals(language) ? TaskTaxonomyEnglish.CATALOG : CATALOG;
    }

    public static Optional<Type> type(String key) { return Optional.ofNullable(key == null ? null : BY_KEY.get(key)); }

    // Name words first (a CARE task may be a temperature check or a deworming), then the care template's kind.
    private static final List<Map.Entry<Pattern, String>> BY_NAME = List.of(
            Map.entry(Pattern.compile("tẩy giun|ký sinh"), "deworm"),
            Map.entry(Pattern.compile("nhiệt"), "temp"),
            Map.entry(Pattern.compile("tiêm|vắc|vac|lmlm|tụ huyết"), "vacc"),
            Map.entry(Pattern.compile("quét da"), "skin"),
            Map.entry(Pattern.compile("cân"), "weigh"),
            Map.entry(Pattern.compile("khám"), "exam"),
            Map.entry(Pattern.compile("điều trị|thuốc"), "treat"),
            Map.entry(Pattern.compile("tắm|chải|móng"), "groom"),
            Map.entry(Pattern.compile("khử trùng|sát trùng"), "sanit"),
            Map.entry(Pattern.compile("dọn|vệ sinh chuồng"), "clean"),
            Map.entry(Pattern.compile("máng uống|nước"), "water"),
            Map.entry(Pattern.compile("cho ăn|cám|khẩu phần|rơm|cỏ"), "feed"),
            Map.entry(Pattern.compile("đếm"), "headcount"));
    private static final Map<String, String> BY_KIND = Map.of("FEED", "feed", "WATER", "water", "CARE", "groom",
            "VACCINE", "vacc", "WEIGH", "weigh", "CLEAN", "clean");

    /** The type of a care plan task: the one it names, else one read from its title, else its kind's. */
    public static String ofPlanTask(String kind, String title, String explicit) {
        if (type(explicit).isPresent()) return explicit;
        String name = title == null ? "" : title.toLowerCase(Locale.ROOT);
        for (var rule : BY_NAME) if (rule.getKey().matcher(name).find()) return rule.getValue();
        return BY_KIND.getOrDefault(kind, "other");
    }
}
