package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Check;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.LogRequest;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The server's checks of a handed-in feeding (design: luồng làm việc, checklist A). The worker reports bags taken
 * from the store, a trough photo, bags poured and a trough photo; the server checks:
 * <ul>
 * <li>BAGS: open bags left in the barn + bags taken - bags poured. Below zero (poured more than there was) FAIL;
 * more than one bag left WARN (take it back to the store).</li>
 * <li>RATION: bags poured against the lot's ration (kg/con x head / bag kg, by half a bag). Half a bag off WARN,
 * a bag or more FAIL.</li>
 * <li>PHOTO_REUSE: a photo identical to one sent before, or the trough before identical to after, FAIL.</li>
 * <li>PACE: the trough after photographed less than 2 minutes after the one before, FAIL.</li>
 * <li>RANDOM: about one in ten feedings is checked anyway, WARN.</li>
 * </ul>
 * BAGS and RATION need the lot's plan (a feeding handed out from it); without it they are left out. Poured off the
 * ration, the worker says why when handing in; the owner reads it with RATION.
 * <p>
 * An accepted feeding goes into the lot's feed log (through the feed module, so the store, feed cost and sync follow)
 * and leaves its open bags in the barn for the next meal.
 */
@Component
class FeedChecks {
    /** A bag when the feed is counted in kg (the usual 25 kg bag). */
    static final BigDecimal BAG_KG = new BigDecimal("25");
    static final BigDecimal HALF = new BigDecimal("0.5");
    static final Duration PACE = Duration.ofMinutes(2);

    private final JdbcTemplate jdbc;
    private final FeedService feeds;
    private final double randomRate;

    FeedChecks(JdbcTemplate jdbc, FeedService feeds, @Value("${operations.review.random-check-rate:0.1}") double randomRate) {
        this.jdbc = jdbc;
        this.feeds = feeds;
        this.randomRate = randomRate;
    }

    /** Where a planned feeding draws from: the lot and its barn, its feed, bag size and ration in bags. */
    record Meal(UUID batch, UUID barn, UUID feed, BigDecimal bagKg, BigDecimal kgPerUnit, BigDecimal rationBags) {}

    /** The spec with its ration in bags, for a feeding handed out from a lot's plan. */
    Spec withRation(UUID farm, Spec spec) {
        if (!spec.taskType().equals("feed")) return spec;
        return spec.withRation(meal(farm, spec.workTaskId()).map(Meal::rationBags).orElse(null));
    }

    /** True when the bags poured differ from a known ration. */
    boolean offRation(UUID farm, UUID task, Spec spec) {
        BigDecimal poured = report(spec).poured();
        BigDecimal ration = meal(farm, task).map(Meal::rationBags).orElse(null);
        return poured != null && ration != null && poured.compareTo(ration) != 0;
    }

    /** What the worker reported, by the order of the feeding's steps: the first and second count, photo. */
    record Report(BigDecimal taken, BigDecimal poured, int beforeStep, int afterStep) {}

    List<Check> check(UUID farm, UUID task, Spec spec, String why) {
        var checks = new ArrayList<Check>();
        Report report = report(spec);
        Optional<Meal> meal = meal(farm, task);
        if (meal.isPresent() && report.taken() != null && report.poured() != null) {
            Meal m = meal.get();
            BigDecimal there = openBags(farm, m.barn(), m.feed()).add(report.taken());
            BigDecimal left = there.subtract(report.poured());
            checks.add(left.signum() < 0
                    ? new Check("BAGS", "FAIL", "Báo đổ " + bags(report.poured()) + " nhưng chỉ có " + bags(there))
                    : left.compareTo(BigDecimal.ONE) > 0
                            ? new Check("BAGS", "WARN", "Còn " + bags(left) + " ở chuồng, nên trả kho")
                            : new Check("BAGS", "PASS", "Còn " + bags(left) + " dở ở chuồng"));
            if (m.rationBags() != null) {
                BigDecimal off = report.poured().subtract(m.rationBags());
                String line = "Đổ " + bags(report.poured()) + ", định mức " + bags(m.rationBags())
                        + (off.signum() != 0 && why != null ? ". Lý do: " + why : "");
                checks.add(off.abs().compareTo(BigDecimal.ONE) >= 0 ? new Check("RATION", "FAIL", line)
                        : off.signum() != 0 ? new Check("RATION", "WARN", line) : new Check("RATION", "PASS", line));
            }
        }
        var before = photos(farm, task, report.beforeStep());
        var after = photos(farm, task, report.afterStep());
        if (!before.isEmpty() && !after.isEmpty()) {
            var hashes = new ArrayList<String>();
            before.forEach(p -> hashes.add(p.sha256()));
            boolean same = after.stream().anyMatch(p -> hashes.contains(p.sha256()));
            after.forEach(p -> hashes.add(p.sha256()));
            boolean reused = reused(farm, task, hashes);
            checks.add(same ? new Check("PHOTO_REUSE", "FAIL", "Ảnh máng trước và sau giống hệt")
                    : reused ? new Check("PHOTO_REUSE", "FAIL", "Ảnh trùng ảnh đã gửi trước đây")
                            : new Check("PHOTO_REUSE", "PASS", "Ảnh mới, chụp trong app"));
            Instant lastBefore = before.stream().map(Photo::at).max(Instant::compareTo).orElseThrow();
            Instant firstAfter = after.stream().map(Photo::at).min(Instant::compareTo).orElseThrow();
            Duration gap = Duration.between(lastBefore, firstAfter);
            String line = "Ảnh sau cách ảnh trước " + (gap.toMinutes() >= 1 ? gap.toMinutes() + " phút" : gap.toSeconds() + " giây");
            checks.add(gap.compareTo(PACE) < 0 ? new Check("PACE", "FAIL", line) : new Check("PACE", "PASS", line));
        }
        if (ThreadLocalRandom.current().nextDouble() < randomRate)
            checks.add(new Check("RANDOM", "WARN", "Trúng kiểm ngẫu nhiên"));
        return checks;
    }

    /** An accepted feeding: into the lot's feed log at the time it was handed in, and its open bags into the barn. */
    void settle(UUID farm, UUID task, Spec spec, LocalDateTime fedAt) {
        Report report = report(spec);
        Optional<Meal> meal = meal(farm, task);
        if (meal.isEmpty() || report.taken() == null || report.poured() == null) return;
        Meal m = meal.get();
        if (report.poured().signum() > 0 && m.kgPerUnit() != null && m.kgPerUnit().signum() > 0) {
            BigDecimal quantity = report.poured().multiply(m.bagKg()).divide(m.kgPerUnit(), 3, RoundingMode.HALF_UP);
            feeds.createLog(farm, "work-task-feed:" + task, new LogRequest(null, m.batch(), m.feed(), null, null, quantity, fedAt,
                    "Việc cho ăn đã duyệt: " + bags(report.poured())));
        }
        BigDecimal left = openBags(farm, m.barn(), m.feed()).add(report.taken()).subtract(report.poured()).max(BigDecimal.ZERO);
        jdbc.update("""
                INSERT INTO barn_feed_bags(farm_id, barn_id, feed_type_id, open_bags) VALUES (?,?,?,?)
                ON CONFLICT (farm_id, barn_id, feed_type_id) DO UPDATE SET open_bags=EXCLUDED.open_bags, updated_at=now()
                """, farm, m.barn(), m.feed(), left);
    }

    static Report report(Spec spec) {
        Map<Integer, Object> sent = new java.util.HashMap<>();
        for (Submitted s : spec.submitted()) sent.put(s.index(), s.value());
        var counts = new ArrayList<Integer>();
        var photos = new ArrayList<Integer>();
        for (int i = 0; i < spec.evidence().size(); i++) {
            String kind = spec.evidence().get(i).kind();
            if (kind.equals("num")) counts.add(i);
            if (kind.equals("cam")) photos.add(i);
        }
        return new Report(counts.size() > 0 ? number(sent.get(counts.get(0))) : null,
                counts.size() > 1 ? number(sent.get(counts.get(1))) : null,
                photos.size() > 0 ? photos.get(0) : -1, photos.size() > 1 ? photos.get(1) : -1);
    }

    private static BigDecimal number(Object value) {
        return value instanceof Number n ? new BigDecimal(n.toString()) : null;
    }

    private Optional<Meal> meal(UUID farm, UUID task) {
        var rows = jdbc.queryForList("""
                SELECT p.tasks, pb.barn_id, s.plan_slot, s.production_batch_id
                FROM work_task_specs s
                JOIN production_batch_care_plans p ON p.farm_id=s.farm_id AND p.production_batch_id=s.production_batch_id
                JOIN production_batches pb ON pb.farm_id=s.farm_id AND pb.id=s.production_batch_id
                WHERE s.farm_id=? AND s.work_task_id=?
                """, farm, task);
        if (rows.isEmpty() || rows.get(0).get("barn_id") == null || rows.get(0).get("plan_slot") == null) return Optional.empty();
        var row = rows.get(0);
        UUID barn = (UUID) row.get("barn_id"), batch = (UUID) row.get("production_batch_id");
        String slot = (String) row.get("plan_slot");
        var item = jdbc.queryForList("""
                SELECT t->>'feedTypeId' AS feed, (t->>'quantity')::numeric AS quantity, t->>'unit' AS unit
                FROM jsonb_array_elements(?::jsonb) t WHERE (t->>'time')::time = ?::time AND t->>'title' = ?
                """, row.get("tasks").toString(), slot.substring(0, slot.indexOf('|')), slot.substring(slot.indexOf('|') + 1));
        if (item.isEmpty() || item.get(0).get("feed") == null) return Optional.empty();
        UUID feed = UUID.fromString((String) item.get(0).get("feed"));
        var type = jdbc.queryForList("SELECT unit, kg_per_unit FROM feed_types WHERE farm_id=? AND id=?", farm, feed);
        if (type.isEmpty()) return Optional.empty();
        String unit = (String) type.get(0).get("unit");
        BigDecimal perUnit = (BigDecimal) type.get(0).get("kg_per_unit");
        BigDecimal bagKg = unit != null && unit.toLowerCase().contains("bao") && perUnit != null ? perUnit : BAG_KG;
        return Optional.of(new Meal(batch, barn, feed, bagKg, perUnit, ration(farm, barn, batch, (BigDecimal) item.get(0).get("quantity"),
                (String) item.get(0).get("unit"), bagKg)));
    }

    /** The ration in bags, rounded to half a bag; null when the plan's amount is not in kg. */
    private BigDecimal ration(UUID farm, UUID barn, UUID batch, BigDecimal quantity, String unit, BigDecimal bagKg) {
        if (quantity == null || unit == null) return null;
        String u = unit.strip().toLowerCase();
        BigDecimal kg;
        if (u.equals("kg/con")) {
            Integer heads = jdbc.queryForObject("""
                    SELECT count(*) FROM cattle WHERE farm_id=? AND production_batch_id=? AND barn_id=?
                      AND status='ACTIVE' AND deleted_at IS NULL
                    """, Integer.class, farm, batch, barn);
            kg = quantity.multiply(BigDecimal.valueOf(heads == null ? 0 : heads));
        } else if (u.equals("kg")) {
            kg = quantity;
        } else {
            return null;
        }
        return kg.multiply(BigDecimal.TWO).divide(bagKg, 0, RoundingMode.HALF_UP).divide(BigDecimal.TWO, 1, RoundingMode.UNNECESSARY);
    }

    private BigDecimal openBags(UUID farm, UUID barn, UUID feed) {
        var rows = jdbc.queryForList("SELECT open_bags FROM barn_feed_bags WHERE farm_id=? AND barn_id=? AND feed_type_id=?",
                BigDecimal.class, farm, barn, feed);
        return rows.isEmpty() ? BigDecimal.ZERO : rows.get(0);
    }

    record Photo(String sha256, Instant at) {}

    private List<Photo> photos(UUID farm, UUID task, int step) {
        if (step < 0) return List.of();
        return jdbc.query("""
                SELECT a.sha256, a.created_at FROM work_task_evidence_files f
                JOIN work_task_evidence_file_links l ON l.evidence_file_id=f.id
                JOIN attachments a ON a.id=l.attachment_id
                WHERE f.farm_id=? AND f.work_task_id=? AND f.evidence_index=? AND a.sha256 IS NOT NULL
                """, (r, n) -> new Photo(r.getString(1), r.getTimestamp(2).toInstant()), farm, task, step);
    }

    /** True when any of these photos was sent before for other work of the farm. */
    private boolean reused(UUID farm, UUID task, List<String> hashes) {
        if (hashes.isEmpty()) return false;
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM attachments WHERE farm_id=? AND sha256 = ANY(?)
                  AND (work_task_id IS NULL OR work_task_id<>?) AND state NOT IN ('DELETED','DELETE_PENDING')
                """, Integer.class, farm, hashes.toArray(String[]::new), task);
        return n != null && n > 0;
    }

    private static String bags(BigDecimal n) {
        return n.stripTrailingZeros().toPlainString().replace('.', ',') + " bao";
    }
}
