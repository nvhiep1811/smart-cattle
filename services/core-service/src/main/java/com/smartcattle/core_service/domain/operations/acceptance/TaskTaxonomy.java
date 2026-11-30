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
 * cam ảnh, vid video, doc giấy tờ, num số đếm, kg cân, temp nhiệt độ, tag thẻ tai, ok xác nhận, trough máng (Còn LEFT /
 * Hết EMPTY).
 */
public final class TaskTaxonomy {
    private TaskTaxonomy() {}

    public record Group(String key, String name, String color) {}
    public record Evidence(String kind, String label, boolean optional) {
        static Evidence of(String kind, String label) { return new Evidence(kind, label, false); }
        static Evidence maybe(String kind, String label) { return new Evidence(kind, label, true); }
    }
    /**
     * reviewLevel: auto tự qua, light duyệt nhanh, verify đối soát, strict bắt buộc duyệt. target: what it is done to.
     * subject: the task sheet's group — cow (work on the lot's cows, counted by them), site (a barn or area checklist,
     * never counting cows) or stock (the store, outside a lot's plan).
     */
    public record Type(String key, String group, String name, String target, String reviewLevel, List<Evidence> evidence,
            String subject) {}
    public record Catalog(List<Group> groups, List<Type> types, List<String> evidenceKinds, List<String> reviewLevels) {}

    public static final List<String> KINDS = List.of("cam", "vid", "doc", "num", "kg", "temp", "tag", "ok", "trough");

    /** Kinds work may ask for now: video is listed (labels, icons) but not open yet. */
    public static boolean asked(String kind) {
        return KINDS.contains(kind) && !"vid".equals(kind);
    }
    public static final List<String> LEVELS = List.of("auto", "light", "verify", "strict");
    /**
     * Work only the case book gives, never set on other work or in a lot's plan: a cow is culled from its case, and
     * treated by the protocol applied to its case (its days' doses by weight, written into the case). Medicine for a
     * whole lot is deworm (Tẩy giun, thuốc định kỳ).
     */
    public static final Set<String> CASE_ONLY = Set.of("cull", "treat");
    /** Evidence a worker types in; photos and videos arrive with file upload. */
    public static final Set<String> VALUE_KINDS = Set.of("doc", "num", "kg", "temp", "tag", "ok", "trough");

    private static Type t(String key, String group, String subject, String name, String target, String level, Evidence... evidence) {
        return new Type(key, group, name, target, level, List.of(evidence), subject);
    }

    private static Evidence e(String kind, String label) { return Evidence.of(kind, label); }

    public static final Catalog CATALOG = new Catalog(
            List.of(new Group("life", "Vòng đời bò", "#dc2626"), new Group("vet", "Thú y", "#2563eb"),
                    new Group("stock", "Kho", "#a16207"), new Group("care", "Chăm sóc", "#0f766e"),
                    new Group("measure", "Đo đếm", "#7c3aed"), new Group("site", "Cơ sở & việc lẻ", "#64748b")),
            List.of(
                    // Nhập bò: every cow of the intake recorded one by one (its tag, weight, temperature, condition and barn),
                    // checked against the owner's intake order. Its purchase papers are documents of the intake (tủ hồ sơ
                    // của lô, LotDocumentService), not a photo step.
                    t("intake", "life", "cow", "Nhập bò", "Con", "verify", e("tag", "Thẻ tai từng con"), e("kg", "Cân từng con"),
                            e("temp", "Nhiệt độ từng con"), e("ok", "Tình trạng, chuồng từng con")),
                    t("move", "life", "cow", "Chuyển chuồng", "Con", "light", e("tag", "Thẻ tai")),
                    t("sell", "life", "cow", "Xuất bán", "Con / lô", "strict", e("kg", "Phiếu cân"), e("doc", "Giá, người mua")),
                    // Tiêu huỷ: only a cow of the case book is culled, its reason (died, sick past saving…) said when the case
                    // closes; the work is given from the case (CaseCullService), never as other work (CASE_ONLY).
                    t("cull", "life", "cow", "Tiêu huỷ", "Con", "strict", e("doc", "Biên bản thú y"), e("cam", "Ảnh, vị trí")),
                    t("vacc", "vet", "cow", "Tiêm phòng", "Lô / con", "verify", e("cam", "Nhãn lọ thuốc"), e("doc", "Số lô thuốc"), e("cam", "Ảnh tiêm từng con")),
                    t("deworm", "vet", "cow", "Tẩy giun, thuốc định kỳ", "Lô / con", "verify", e("tag", "Thẻ tai"), e("doc", "Liều")),
                    t("exam", "vet", "cow", "Khám bệnh", "Con", "light", e("doc", "Triệu chứng"), e("cam", "Ảnh")),
                    t("treat", "vet", "cow", "Điều trị", "Con", "auto", e("doc", "Thuốc, liều")),
                    t("stockin", "stock", "stock", "Nhập kho", "Mặt hàng", "strict", e("num", "Số lượng nhận"),
                            e("cam", "Ảnh biên nhận, hoá đơn"), e("cam", "Ảnh hàng nhận")),
                    t("stockcount", "stock", "stock", "Kiểm kho", "Kho", "light", e("num", "Số đếm")),
                    // Feeding in three steps (design 2026-11-15): the trough photographed and said Còn or Hết, the whole
                    // bags poured (the suggestion filled in), the bags photographed.
                    t("feed", "care", "cow", "Cho ăn", "Chuồng", "auto", e("cam", "Ảnh máng trước khi đổ"),
                            e("trough", "Máng còn hay hết"), e("num", "Số bao đã đổ"), e("cam", "Ảnh các bao đã đổ")),
                    t("water", "care", "site", "Cho uống, máng nước", "Chuồng", "auto", e("cam", "Ảnh máng trước khi châm"),
                            e("trough", "Máng còn nước hay hết"), e("cam", "Ảnh máng sau khi châm")),
                    t("clean", "care", "site", "Dọn chuồng", "Chuồng", "auto", e("cam", "Ảnh nền chuồng trước khi dọn"),
                            e("cam", "Ảnh nền chuồng sau khi dọn")),
                    // Tắm and Cắt móng: each cow of the lot (or those named) photographed after it (design 2026-11-15).
                    t("bath", "care", "cow", "Tắm", "Con / lô", "light", e("cam", "Ảnh từng con sau khi tắm")),
                    t("hoof", "care", "cow", "Cắt móng", "Con / lô", "light", e("cam", "Ảnh móng từng con")),
                    // Đo đếm is two kinds of work (design: một loại cập nhật thông số, 2026-11-14).
                    // Cập nhật thông số: the full check of a cow (nhiệt, cân, tình trạng, bộ ảnh da), one ticket per cow held
                    // for the owner and written into its record once accepted (ReadingReviewService). Given for one cow,
                    // some cows or a lot, it lists them (work_task_targets) and each cow's ticket is its row; a worker's
                    // own check of a cow is a ticket of its own. Plain photos go along as an optional photo step.
                    t("readings", "measure", "cow", "Cập nhật thông số", "Con / lô", "light", Evidence.maybe("cam", "Ảnh đính kèm"),
                            // Sent at once: the cow where it was taken, before sending.
                            Evidence.maybe("cam", "Ảnh tách bò")),
                    // Kiểm tra đàn: a lot's cows looked over one by one, each Ổn, a ticket of its readings when it shows
                    // signs, or not found (with a note, for the owner).
                    t("herdcheck", "measure", "cow", "Kiểm tra đàn", "Lô", "auto"),
                    t("sanit", "site", "site", "Vệ sinh, khử trùng", "Khu vực", "light", e("cam", "Ảnh trước khi phun"),
                            e("cam", "Ảnh sau khi phun")),
                    t("other", "site", "site", "Việc khác", "Khu vực", "light", e("cam", "Ảnh"))),
            KINDS, LEVELS);

    private static final Map<String, Type> BY_KEY = CATALOG.types().stream().collect(Collectors.toMap(Type::key, Function.identity()));

    /** The catalog worded in a shipped language ("vi" source, "en"); keys are the same in every language. */
    public static Catalog catalog(String language) {
        return "en".equals(language) ? TaskTaxonomyEnglish.CATALOG : CATALOG;
    }

    public static Optional<Type> type(String key) { return Optional.ofNullable(key == null ? null : BY_KEY.get(key)); }

    // Name words first (a CARE task may be a check of the cows or a deworming), then the care template's kind. Any
    // measuring (nhiệt, cân, da) is the one Cập nhật thông số; counting or looking over the herd is Kiểm tra đàn.
    private static final List<Map.Entry<Pattern, String>> BY_NAME = List.of(
            Map.entry(Pattern.compile("tẩy giun|ký sinh"), "deworm"),
            Map.entry(Pattern.compile("kiểm tra đàn|đếm"), "herdcheck"),
            Map.entry(Pattern.compile("nhiệt|thông số|quét da|cân"), "readings"),
            Map.entry(Pattern.compile("tiêm|vắc|vac|lmlm|tụ huyết"), "vacc"),
            Map.entry(Pattern.compile("khám"), "exam"),
            // A lot's medicine is the periodic kind; treating a cow is its case's.
            Map.entry(Pattern.compile("điều trị|thuốc"), "deworm"),
            Map.entry(Pattern.compile("móng"), "hoof"),
            Map.entry(Pattern.compile("tắm|chải"), "bath"),
            Map.entry(Pattern.compile("khử trùng|sát trùng"), "sanit"),
            Map.entry(Pattern.compile("dọn|vệ sinh chuồng"), "clean"),
            Map.entry(Pattern.compile("máng uống|nước"), "water"),
            Map.entry(Pattern.compile("cho ăn|cám|khẩu phần|rơm|cỏ"), "feed"));
    private static final Map<String, String> BY_KIND = Map.of("FEED", "feed", "WATER", "water", "CARE", "other",
            "VACCINE", "vacc", "WEIGH", "readings", "CLEAN", "clean");

    /** The type of a care plan task: the one it names, else one read from its title, else its kind's. */
    public static String ofPlanTask(String kind, String title, String explicit) {
        if (type(explicit).isPresent()) return explicit;
        String name = title == null ? "" : title.toLowerCase(Locale.ROOT);
        for (var rule : BY_NAME) if (rule.getKey().matcher(name).find()) return rule.getValue();
        return BY_KIND.getOrDefault(kind, "other");
    }
}
