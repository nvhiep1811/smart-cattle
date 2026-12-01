package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.notifications.api.WorkReviewNotifications;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Check;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.LogRequest;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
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
 * The server's checks of a handed-in feeding (design: cho ăn ba bước, 2026-11-15). The worker photographs the trough and
 * says Còn (feed left) or Hết (eaten up), pours whole bags (the suggestion filled in) and photographs the bags; the server
 * checks:
 * <ul>
 * <li>RATION: the bags poured against the suggestion (the lot's ration in bags a head × its cows in the barn, and the
 * bags its appetite added or took off). Poured as suggested PASS; otherwise WARN, with the worker's reason.</li>
 * <li>PHOTO_REUSE: the trough and the bags in one photo, or a photo sent before for other work, FAIL.</li>
 * <li>RANDOM: about one in ten feedings is checked anyway, WARN.</li>
 * </ul>
 * RATION needs the lot's plan (a feeding handed out from it); without it it is left out.
 * <p>
 * An accepted feeding goes into the lot's feed log (through the feed module, so the store, feed cost and sync follow),
 * and its trough into the lot's appetite: three days running eaten up add a bag to each meal, three of leftovers take
 * one off (Appetite); the owner is told.
 */
@Component
class FeedChecks {
    private final JdbcTemplate jdbc;
    private final FeedService feeds;
    private final WorkReviewNotifications notifications;
    private final double randomRate;
    /** How far from its meal time a feeding may be done and still pass on its own. */
    private final java.time.Duration mealWindow;

    FeedChecks(JdbcTemplate jdbc, FeedService feeds, WorkReviewNotifications notifications,
            @Value("${operations.review.random-check-rate:0.1}") double randomRate,
            @Value("${operations.review.meal-window:PT3H}") java.time.Duration mealWindow) {
        this.jdbc = jdbc;
        this.feeds = feeds;
        this.notifications = notifications;
        this.randomRate = randomRate;
        this.mealWindow = mealWindow;
    }

    /** Where a planned feeding draws from: the lot and its barn, its feed (counted in bags), the bags suggested. */
    record Meal(UUID batch, UUID barn, UUID feed, BigDecimal appetite, int heads, BigDecimal rationBags) {}

    /** The spec with the bags suggested, for a feeding handed out from a lot's plan. */
    Spec withRation(UUID farm, Spec spec) {
        if (!spec.taskType().equals("feed")) return spec;
        return spec.withRation(meal(farm, spec.workTaskId()).map(Meal::rationBags).orElse(null));
    }

    /** True when the bags poured differ from the suggestion. */
    boolean offRation(UUID farm, UUID task, Spec spec) {
        BigDecimal poured = report(spec).poured();
        BigDecimal ration = meal(farm, task).map(Meal::rationBags).orElse(null);
        return poured != null && ration != null && poured.compareTo(ration) != 0;
    }

    /** What the worker reported, by the order of the feeding's steps: the trough, the bags poured, the two photos. */
    record Report(String trough, BigDecimal poured, int troughStep, int bagsStep) {}

    List<Check> check(UUID farm, UUID task, Spec spec, String why) {
        var checks = new ArrayList<Check>();
        Report report = report(spec);
        Optional<Meal> meal = meal(farm, task);
        if (meal.isPresent() && meal.get().rationBags() != null && report.poured() != null) {
            BigDecimal suggested = meal.get().rationBags();
            boolean off = report.poured().compareTo(suggested) != 0;
            String line = "Đổ " + bags(report.poured()) + ", gợi ý " + bags(suggested) + (off && why != null ? ". Lý do: " + why : "");
            checks.add(new Check("RATION", off ? "WARN" : "PASS", line));
        }
        var trough = photos(farm, task, report.troughStep());
        var poured = photos(farm, task, report.bagsStep());
        if (!trough.isEmpty() && !poured.isEmpty()) {
            boolean same = poured.stream().anyMatch(trough::contains);
            var hashes = new ArrayList<String>(trough);
            hashes.addAll(poured);
            checks.add(same ? new Check("PHOTO_REUSE", "FAIL", "Ảnh máng và ảnh bao giống hệt")
                    : reused(farm, task, hashes) ? new Check("PHOTO_REUSE", "FAIL", "Ảnh trùng ảnh đã gửi trước đây")
                            : new Check("PHOTO_REUSE", "PASS", "Ảnh mới, chụp trong app"));
        }
        if (ThreadLocalRandom.current().nextDouble() < randomRate)
            checks.add(new Check("RANDOM", "WARN", "Trúng kiểm ngẫu nhiên"));
        return checks;
    }

    /** An accepted feeding: into the lot's feed log at the time it was handed in, and its trough into the lot's appetite. */
    void settle(UUID farm, UUID task, Spec spec, LocalDateTime fedAt) {
        settle(farm, task, spec, fedAt, null);
    }

    /** An accepted feeding with explicit worker provenance (fedBy = handedInBy user). */
    void settle(UUID farm, UUID task, Spec spec, LocalDateTime fedAt, UUID fedBy) {
        Report report = report(spec);
        Optional<Meal> meal = meal(farm, task);
        if (meal.isEmpty() || report.poured() == null) return;
        Meal m = meal.get();
        if (report.poured().signum() > 0)
            feeds.createTaskLog(farm, "work-task-feed:" + task, new LogRequest(null, m.batch(), m.feed(), null, null, report.poured(),
                    fedAt, "Việc cho ăn đã duyệt: " + bags(report.poured())), task, fedBy);
        if (report.trough() == null) return;
        LocalDate day = fedAt.toLocalDate();
        jdbc.update("INSERT INTO lot_feed_troughs(farm_id,production_batch_id,feed_type_id,fed_on,trough,work_task_id) VALUES (?,?,?,?,?,?)",
                farm, m.batch(), m.feed(), day, report.trough(), task);
        follow(farm, task, m, day);
    }

    /** Three days running eaten up add a bag to each meal, three of leftovers take one off (never below one bag a meal). */
    private void follow(UUID farm, UUID task, Meal m, LocalDate day) {
        var since = jdbc.queryForList("SELECT since FROM lot_feed_appetite WHERE production_batch_id=? AND feed_type_id=?",
                LocalDate.class, m.batch(), m.feed());
        var days = jdbc.query("""
                SELECT fed_on, bool_or(trough='LEFT'), bool_or(trough='EMPTY') FROM lot_feed_troughs
                WHERE production_batch_id=? AND feed_type_id=? AND fed_on > ? GROUP BY fed_on ORDER BY fed_on
                """, (r, n) -> new Appetite.Day(r.getObject(1, LocalDate.class), r.getBoolean(2), r.getBoolean(3)),
                m.batch(), m.feed(), since.isEmpty() ? LocalDate.of(1970, 1, 1) : since.get(0));
        int change = Appetite.change(days);
        if (change == 0 || m.rationBags() == null || (change < 0 && m.rationBags().compareTo(BigDecimal.ONE) <= 0)) return;
        jdbc.update("""
                INSERT INTO lot_feed_appetite(farm_id,production_batch_id,feed_type_id,bags,heads,since) VALUES (?,?,?,?,?,?)
                ON CONFLICT (production_batch_id, feed_type_id)
                DO UPDATE SET bags=EXCLUDED.bags, heads=EXCLUDED.heads, since=EXCLUDED.since, updated_at=now()
                """, farm, m.batch(), m.feed(), m.appetite().add(BigDecimal.valueOf(change)),
                m.heads() > 0 ? m.heads() : null, day);
        String lot = jdbc.queryForObject("SELECT name FROM production_batches WHERE id=?", String.class, m.batch());
        notifications.appetite(farm, task, lot + ": " + (change > 0 ? "thêm 1 bao mỗi bữa" : "bớt 1 bao mỗi bữa"),
                (change > 0 ? "3 ngày liền máng hết" : "3 ngày liền máng còn") + " · mỗi bữa "
                        + bags(m.rationBags().add(BigDecimal.valueOf(change))));
    }

    static Report report(Spec spec) {
        Map<Integer, Object> sent = new java.util.HashMap<>();
        for (Submitted s : spec.submitted()) sent.put(s.index(), s.value());
        String trough = null;
        BigDecimal poured = null;
        var photos = new ArrayList<Integer>();
        for (int i = 0; i < spec.evidence().size(); i++) {
            String kind = spec.evidence().get(i).kind();
            if (kind.equals("trough") && sent.get(i) instanceof String s) trough = s;
            if (kind.equals("num") && poured == null) poured = number(sent.get(i));
            if (kind.equals("cam")) photos.add(i);
        }
        return new Report(trough, poured, photos.size() > 0 ? photos.get(0) : -1, photos.size() > 1 ? photos.get(1) : -1);
    }

    private static BigDecimal number(Object value) {
        return value instanceof Number n ? new BigDecimal(n.toString()) : null;
    }

    /**
     * TIMING: a feeding done more than the meal window (3 h) from its meal (the plan item's slot on its day, else the
     * task's start) is a WARN, so it waits for the owner: "Làm lúc 00:30 01/12 · bữa 16:00 30/11 · trễ 8 giờ 30".
     */
    Optional<Check> timing(UUID farm, UUID task, LocalDateTime doneAt) {
        LocalDateTime meal = mealTime(farm, task);
        if (meal == null || doneAt == null) return Optional.empty();
        long minutes = java.time.Duration.between(meal, doneAt).toMinutes();
        if (Math.abs(minutes) <= mealWindow.toMinutes()) return Optional.empty();
        var hm = java.time.format.DateTimeFormatter.ofPattern("HH:mm dd/MM");
        long abs = Math.abs(minutes), days = abs / (24 * 60), hours = abs % (24 * 60) / 60, mins = abs % 60;
        String gap = days > 0 ? days + " ngày" + (hours > 0 ? " " + hours + " giờ" : "")
                : hours + " giờ" + (mins > 0 ? " " + mins : "");
        return Optional.of(new Check("TIMING", "WARN", "Làm lúc " + doneAt.format(hm) + " · bữa " + meal.format(hm)
                + " · " + (minutes > 0 ? "trễ " : "sớm ") + gap));
    }

    /** The meal a feed task is for: its plan item's slot time on the plan day, else its planned start. */
    LocalDateTime mealTime(UUID farm, UUID task) {
        var rows = jdbc.queryForList("""
                SELECT s.plan_date, s.plan_slot, COALESCE(t.planned_starts_at, t.scheduled_at) AS start
                FROM work_task_specs s JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id
                WHERE s.farm_id=? AND s.work_task_id=?
                """, farm, task);
        if (rows.isEmpty()) return null;
        var row = rows.get(0);
        Object day = row.get("plan_date");
        Object slot = row.get("plan_slot");
        if (day instanceof java.sql.Date date && slot instanceof String s && s.length() >= 5) {
            try {
                return date.toLocalDate().atTime(LocalTime.parse(s.substring(0, 5)));
            } catch (java.time.format.DateTimeParseException ignored) {
                // A slot without a clock time: fall back to the planned start.
            }
        }
        Object start = row.get("start");
        return start instanceof java.sql.Timestamp ts ? ts.toLocalDateTime() : null;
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
                SELECT t->>'feedTypeId' AS feed, (t->>'quantity')::numeric AS quantity
                FROM jsonb_array_elements(?::jsonb) t WHERE (t->>'time')::time = ?::time AND t->>'title' = ?
                """, row.get("tasks").toString(), slot.substring(0, slot.indexOf('|')), slot.substring(slot.indexOf('|') + 1));
        if (item.isEmpty() || item.get(0).get("feed") == null) return Optional.empty();
        UUID feed = UUID.fromString((String) item.get(0).get("feed"));
        int heads = heads(farm, barn, batch);
        BigDecimal bagsAHead = (BigDecimal) item.get(0).get("quantity");
        BigDecimal plan = bagsAHead == null ? null : bagsAHead.multiply(BigDecimal.valueOf(heads));
        BigDecimal appetite = jdbc.query("SELECT bags, heads FROM lot_feed_appetite WHERE production_batch_id=? AND feed_type_id=?",
                (r, n) -> Appetite.scaled(r.getBigDecimal("bags"), (Integer) r.getObject("heads"), heads), batch, feed)
                .stream().findFirst().orElse(BigDecimal.ZERO);
        BigDecimal suggested = plan == null ? null : plan.add(appetite).max(BigDecimal.ONE);
        return Optional.of(new Meal(batch, barn, feed, appetite, heads, suggested));
    }

    /** The lot's cows in its barns now (isolation aside): the plan's bags a head are poured for each of them. */
    private int heads(UUID farm, UUID barn, UUID batch) {
        Integer heads = jdbc.queryForObject("""
                SELECT count(*) FROM cattle c WHERE c.farm_id=? AND c.production_batch_id=? AND c.status='ACTIVE' AND c.deleted_at IS NULL
                  AND (c.barn_id=? OR EXISTS(SELECT 1 FROM lot_barns lb WHERE lb.farm_id=c.farm_id
                       AND lb.production_batch_id=c.production_batch_id AND lb.barn_id=c.barn_id))
                """, Integer.class, farm, batch, barn);
        return heads == null ? 0 : heads;
    }

    /** The photos of one step of a task, by content. */
    private List<String> photos(UUID farm, UUID task, int step) {
        if (step < 0) return List.of();
        return jdbc.queryForList("""
                SELECT a.sha256 FROM work_task_evidence_files f
                JOIN work_task_evidence_file_links l ON l.evidence_file_id=f.id
                JOIN attachments a ON a.id=l.attachment_id
                WHERE f.farm_id=? AND f.work_task_id=? AND f.evidence_index=? AND a.sha256 IS NOT NULL
                """, String.class, farm, task, step);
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
