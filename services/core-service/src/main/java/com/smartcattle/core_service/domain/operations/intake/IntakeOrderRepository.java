package com.smartcattle.core_service.domain.operations.intake;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.acceptance.ReadingsTriage;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.BarnOption;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.CattleIntake;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Line;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.LineRecord;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Order;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Scan;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.SelfCow;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.SelfIntakeRequest;
import com.smartcattle.core_service.domain.operations.shared.SkinSet;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class IntakeOrderRepository {
    private static final TypeReference<List<String>> TEXTS = new TypeReference<>() { };
    private static final TypeReference<List<ReadingsTriage.Signal>> SIGNALS = new TypeReference<>() { };
    private static final String FREE = """
            (b.capacity - (SELECT count(*) FROM cattle c WHERE c.farm_id=b.farm_id AND c.barn_id=b.id AND c.status='ACTIVE'
                AND c.deleted_at IS NULL))""";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    /** An order's line as the accepting owner needs it. */
    public record Pending(UUID id, int position, String earTagCode, BigDecimal weightKg, BigDecimal temperature,
            boolean healthy, List<String> signs, List<String> otherSigns, UUID barnId, LocalDateTime recordedAt, UUID recordedBy,
            UUID cattleId) { }

    /** The order's head, for accepting it. */
    public record Head(UUID id, String breed, UUID careTemplateId, UUID barnId, Integer ageMonths, String source,
            BigDecimal pricePerHead, String sex) { }

    /** Where a scan's image is kept. */
    public record ScanFile(UUID id, String objectKey) { }

    public Optional<String> templateName(UUID farm, UUID template) {
        return jdbc.queryForList("SELECT name FROM care_templates WHERE farm_id=? AND id=? AND scope='LOT'", String.class, farm, template)
                .stream().findFirst();
    }

    /** The barn's name when it is the farm's, in use and no isolation barn (an intake goes into a lot's barn). */
    public Optional<String> lotBarn(UUID farm, UUID barn) {
        return jdbc.queryForList("SELECT name FROM barns WHERE farm_id=? AND id=? AND status='ACTIVE' AND purpose IS DISTINCT FROM 'ISOLATION'",
                String.class, farm, barn).stream().findFirst();
    }

    /** The barn's name when it is an active isolation barn of this farm. */
    public Optional<String> isolationBarn(UUID farm, UUID barn) {
        return jdbc.queryForList("SELECT name FROM barns WHERE farm_id=? AND id=? AND status='ACTIVE' AND purpose='ISOLATION'",
                String.class, farm, barn).stream().findFirst();
    }

    /**
     * 1 chuồng = 1 lô: cows come in only into a barn with no cow, no running lot and no other intake still to come
     * (one given and not yet accepted or called off).
     */
    public boolean empty(UUID farm, UUID barn) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT NOT EXISTS(SELECT 1 FROM cattle WHERE farm_id=? AND barn_id=? AND status='ACTIVE' AND deleted_at IS NULL)
                   AND NOT EXISTS(SELECT 1 FROM lot_barns WHERE farm_id=? AND barn_id=?)
                   AND NOT EXISTS(SELECT 1 FROM pending_intake_barns WHERE farm_id=? AND barn_id=?)
                """, Boolean.class, farm, barn, farm, barn, farm, barn));
    }

    public int free(UUID farm, UUID barn) {
        Integer n = jdbc.queryForObject("SELECT " + FREE + " FROM barns b WHERE b.farm_id=? AND b.id=?", Integer.class, farm, barn);
        return n == null ? 0 : n;
    }

    /** The running lot of a barn: its id and name. */
    public Optional<Map<String, Object>> runningLot(UUID farm, UUID barn) {
        return jdbc.queryForList("""
                SELECT p.id, p.name FROM lot_barns lb JOIN production_batches p ON p.farm_id=lb.farm_id AND p.id=lb.production_batch_id
                WHERE lb.farm_id=? AND lb.barn_id=? AND p.status='ACTIVE'
                """, farm, barn)
                .stream().findFirst();
    }

    public int fieldWorkers(UUID farm, List<UUID> members) {
        if (members.isEmpty()) return 0;
        var args = new ArrayList<Object>(List.of(farm));
        args.addAll(members);
        Integer n = jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE farm_id=? AND status='ACTIVE' AND farm_role='FIELD_WORKER' AND id IN ("
                + String.join(",", members.stream().map(m -> "?").toList()) + ")", Integer.class, args.toArray());
        return n == null ? 0 : n;
    }

    /** Lines (stock tags first, then tags known on the cows, then cows whose tag is read on arrival). */
    public UUID insert(UUID farm, UUID task, CreateRequest r, List<String> stock, List<String> own, int unknown, List<UUID> places,
            UUID actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO intake_orders(id,farm_id,work_task_id,breed,care_template_id,barn_id,age_months,source,price_per_head,sex,note,created_by)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """, id, farm, task, r.breed().strip(), r.careTemplateId(), r.barnId(), r.ageMonths(), blank(r.source()), r.pricePerHead(), r.sex(),
                blank(r.note()), actor);
        int position = 0;
        // Each cow's barn: the order's barns filled in turn (places has one barn a cow).
        for (String code : stock) line(farm, id, position, code, "STOCK", places.get(position++));
        for (String code : own) line(farm, id, position, code, "ON_COW", places.get(position++));
        for (int i = 0; i < unknown; i++) line(farm, id, position, null, "ON_COW", places.get(position++));
        return id;
    }

    private void line(UUID farm, UUID order, int position, String code, String source, UUID barn) {
        jdbc.update("""
                INSERT INTO intake_order_lines(id,farm_id,order_id,position,ear_tag_code,tag_source,tag_open,barn_id)
                VALUES (?,?,?,?,?,?,?,?)
                """, UUID.randomUUID(), farm, order, position, code, source, "ON_COW".equals(source), barn);
    }

    /** Owner self-entered intake order: no work task, cows enter the herd immediately. */
    public UUID insertSelf(UUID farm, SelfIntakeRequest r, UUID actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO intake_orders(id,farm_id,work_task_id,self_entered,breed,care_template_id,barn_id,age_months,source,price_per_head,sex,created_by)
                VALUES (?,?,NULL,true,?,?,?,?,?,?,?,?)
                """, id, farm, r.breed().strip(), r.careTemplateId(), r.barnId(), r.ageMonths(), blank(r.source()),
                r.pricePerHead(), r.sex(), actor);
        return id;
    }

    /** One admitted cow line of a self-entered intake order. */
    public void insertSelfLine(UUID farm, UUID order, int position, String code, String tagSource, SelfCow c, Boolean healthy,
            List<ReadingsTriage.Signal> signals, UUID barn, UUID actor, LocalDateTime at, UUID cattle) {
        List<String> signs = Boolean.FALSE.equals(healthy) ? list(c.signs()).stream().distinct().toList() : List.of();
        List<String> others = Boolean.FALSE.equals(healthy)
                ? list(c.otherSigns()).stream().map(String::strip).distinct().toList() : List.of();
        jdbc.update("""
                INSERT INTO intake_order_lines(id,farm_id,order_id,position,ear_tag_code,tag_source,tag_open,
                    weight_kg,temperature,healthy,signs,other_signs,signals,barn_id,recorded_at,recorded_by,cattle_id)
                VALUES (?,?,?,?,?,?,false,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,?,?,?)
                """, UUID.randomUUID(), farm, order, position, code, tagSource, c.weightKg(), c.temperature(), healthy,
                write(signs), write(others), writeSignals(signals), barn, at, actor, cattle);
    }

    /** A line's tag as it stands, for setting it. */
    public record LineTag(UUID id, String code, String source, boolean open) { }

    public Optional<LineTag> lineTag(UUID farm, UUID task, int position) {
        return jdbc.query("""
                SELECT l.id, l.ear_tag_code, l.tag_source, l.tag_open FROM intake_order_lines l JOIN intake_orders o ON o.id=l.order_id
                WHERE l.farm_id=? AND o.work_task_id=? AND l.position=? FOR UPDATE OF l
                """, (r, n) -> new LineTag(r.getObject(1, UUID.class), r.getString(2), r.getString(3), r.getBoolean(4)),
                farm, task, position).stream().findFirst();
    }

    /** Whether another cow of the same intake has this tag. */
    public boolean codeInOrder(UUID farm, UUID task, String code, UUID except) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM intake_order_lines l JOIN intake_orders o ON o.id=l.order_id
                    WHERE l.farm_id=? AND o.work_task_id=? AND l.ear_tag_code=? AND l.id<>?)
                """, Boolean.class, farm, task, code, except));
    }

    public void setTag(UUID farm, UUID line, String code, String source) {
        jdbc.update("UPDATE intake_order_lines SET ear_tag_code=?, tag_source=? WHERE farm_id=? AND id=? AND tag_open",
                code, source, farm, line);
    }

    /** Which of these codes a cow of another intake still to be accepted is coming with. */
    public List<String> onOpenIntakes(UUID farm, List<String> codes) {
        if (codes.isEmpty()) return List.of();
        var args = new ArrayList<Object>(List.of(farm));
        args.addAll(codes);
        return jdbc.queryForList("""
                SELECT DISTINCT l.ear_tag_code FROM intake_order_lines l JOIN intake_orders o ON o.id=l.order_id
                JOIN work_tasks w ON w.farm_id=o.farm_id AND w.id=o.work_task_id
                WHERE l.farm_id=? AND l.cattle_id IS NULL AND w.status<>'CANCELLED' AND l.ear_tag_code IN (%s)
                """.formatted(String.join(",", codes.stream().map(c -> "?").toList())), String.class, args.toArray());
    }

    public Optional<Order> byTask(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT o.*, t.name AS template_name, p.id AS lot_id, p.name AS lot_name,
                       -- The order's barns: its own first, then the others its cows fill (isolation aside).
                       (SELECT string_agg(x.name, ', ' ORDER BY x.id=o.barn_id DESC, x.first_line) FROM (
                            SELECT b.id, b.name, min(l.position) AS first_line FROM barns b
                            LEFT JOIN intake_order_lines l ON l.farm_id=b.farm_id AND l.order_id=o.id AND l.barn_id=b.id
                            WHERE b.farm_id=o.farm_id AND b.purpose IS DISTINCT FROM 'ISOLATION' AND (b.id=o.barn_id OR l.id IS NOT NULL)
                            GROUP BY b.id, b.name) x) AS barn_name
                FROM intake_orders o
                LEFT JOIN care_templates t ON t.farm_id=o.farm_id AND t.id=o.care_template_id
                LEFT JOIN lot_barns lb ON lb.farm_id=o.farm_id AND lb.barn_id=o.barn_id
                LEFT JOIN production_batches p ON p.farm_id=lb.farm_id AND p.id=lb.production_batch_id AND p.status='ACTIVE'
                WHERE o.farm_id=? AND o.work_task_id=?
                """, (r, n) -> {
            UUID id = r.getObject("id", UUID.class), barn = r.getObject("barn_id", UUID.class), lot = r.getObject("lot_id", UUID.class);
            String breed = r.getString("breed");
            return new Order(id, r.getObject("work_task_id", UUID.class), breed, r.getObject("care_template_id", UUID.class),
                    r.getString("template_name"), barn, r.getString("barn_name"), lot, r.getString("lot_name"),
                    lot == null && barn != null ? newLotName(breed, r.getTimestamp("created_at").toLocalDateTime().toLocalDate()) : null,
                    (Integer) r.getObject("age_months"), r.getString("source"), r.getBigDecimal("price_per_head"), r.getString("sex"), r.getString("note"),
                    r.getTimestamp("created_at").toInstant(), barn == null ? List.of() : barns(farm, id, barn), lines(farm, id));
        }, farm, task).stream().findFirst();
    }

    /** A new lot is named by its kind and the day it came in (lot history: loại · ngày nhập). */
    static String newLotName(String breed, java.time.LocalDate day) {
        return breed + " · " + day.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM"));
    }

    public Optional<Head> head(UUID farm, UUID task) {
        return jdbc.query("SELECT * FROM intake_orders WHERE farm_id=? AND work_task_id=?", (r, n) -> new Head(r.getObject("id", UUID.class),
                r.getString("breed"), r.getObject("care_template_id", UUID.class), r.getObject("barn_id", UUID.class),
                (Integer) r.getObject("age_months"), r.getString("source"), r.getBigDecimal("price_per_head"), r.getString("sex")),
                farm, task).stream().findFirst();
    }

    /** The order's barns (its own first, then those its cows were placed in), then the farm's isolation barns in use. */
    public List<BarnOption> barns(UUID farm, UUID order, UUID orderBarn) {
        return jdbc.query("SELECT b.id, b.name, b.purpose='ISOLATION' AS isolation, " + FREE + " AS free FROM barns b"
                + " WHERE b.farm_id=? AND b.status='ACTIVE' AND (b.id=? OR b.purpose='ISOLATION'"
                + " OR EXISTS(SELECT 1 FROM intake_order_lines l WHERE l.farm_id=b.farm_id AND l.order_id=? AND l.barn_id=b.id))"
                + " ORDER BY (b.id=?) DESC, b.purpose='ISOLATION', b.name",
                (r, n) -> new BarnOption(r.getObject("id", UUID.class), r.getString("name"), r.getBoolean("isolation"),
                        Math.max(0, r.getInt("free"))), farm, orderBarn, order, orderBarn);
    }

    /** The barn a line's cow goes into as it stands. */
    public Optional<UUID> lineBarn(UUID farm, UUID line) {
        return jdbc.queryForList("SELECT barn_id FROM intake_order_lines WHERE farm_id=? AND id=?", UUID.class, farm, line)
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    /** The barns, not for isolation, the order's cows were recorded into, in line order. */
    public List<UUID> lineBarns(UUID farm, UUID order) {
        return jdbc.queryForList("""
                SELECT l.barn_id FROM intake_order_lines l JOIN barns b ON b.farm_id=l.farm_id AND b.id=l.barn_id
                WHERE l.farm_id=? AND l.order_id=? AND b.purpose IS DISTINCT FROM 'ISOLATION'
                GROUP BY l.barn_id ORDER BY min(l.position)
                """, UUID.class, farm, order);
    }

    private List<Line> lines(UUID farm, UUID order) {
        var scans = scans(farm, "l.order_id=?", order);
        return jdbc.query("""
                SELECT l.*, b.name AS barn_name, b.purpose='ISOLATION' AS isolation,
                       coalesce(m.farm_display_name, u.display_name, u.username) AS recorded_by_name
                FROM intake_order_lines l
                LEFT JOIN barns b ON b.farm_id=l.farm_id AND b.id=l.barn_id
                LEFT JOIN users u ON u.id=l.recorded_by
                LEFT JOIN farm_memberships m ON m.farm_id=l.farm_id AND m.user_id=l.recorded_by
                WHERE l.farm_id=? AND l.order_id=? ORDER BY l.position
                """, (r, n) -> new Line(r.getInt("position"), r.getString("ear_tag_code"), r.getString("tag_source"),
                r.getBoolean("tag_open"), r.getBigDecimal("weight_kg"),
                r.getBigDecimal("temperature"), (Boolean) r.getObject("healthy"), texts(r.getString("signs")),
                texts(r.getString("other_signs")), r.getObject("barn_id", UUID.class), r.getString("barn_name"),
                r.getBoolean("isolation"), r.getObject("recorded_at", LocalDateTime.class), r.getObject("recorded_by", UUID.class),
                r.getString("recorded_by_name"), r.getObject("cattle_id", UUID.class),
                scans.getOrDefault(r.getObject("id", UUID.class), List.of()), signals(r.getString("signals"))), farm, order);
    }

    /** The line of a task's intake at a position: its id. */
    public Optional<UUID> lineAt(UUID farm, UUID task, int position) {
        return jdbc.queryForList("""
                SELECT l.id FROM intake_order_lines l JOIN intake_orders o ON o.id=l.order_id
                WHERE l.farm_id=? AND o.work_task_id=? AND l.position=?
                """, UUID.class, farm, task, position).stream().findFirst();
    }

    public void record(UUID farm, UUID line, LineRecord r, List<ReadingsTriage.Signal> signals, UUID barn, UUID actor,
            LocalDateTime at) {
        jdbc.update("""
                UPDATE intake_order_lines SET weight_kg=?, temperature=?, healthy=?, signs=?::jsonb, other_signs=?::jsonb,
                    signals=?::jsonb, barn_id=?, recorded_at=?, recorded_by=? WHERE farm_id=? AND id=?
                """, r.weightKg(), r.temperature(), r.healthy(), write(r.healthy() ? List.of() : list(r.signs())),
                write(r.healthy() ? List.of() : list(r.otherSigns()).stream().map(String::strip).toList()), writeSignals(signals),
                barn, at, actor, farm, line);
    }

    /** A line as recorded: what its signals are worked out from, and its condition. */
    public record LineState(BigDecimal temperature, Boolean healthy, List<String> signs, List<String> otherSigns) { }

    public LineState lineState(UUID farm, UUID line) {
        return jdbc.queryForObject("SELECT temperature, healthy, signs::text, other_signs::text FROM intake_order_lines WHERE farm_id=? AND id=?",
                (r, n) -> new LineState(r.getBigDecimal(1), (Boolean) r.getObject(2), texts(r.getString(3)), texts(r.getString(4))),
                farm, line);
    }

    /** The line's AI scans, as the triage reads them. */
    public List<ReadingsTriage.Scan> aiScans(UUID farm, UUID line) {
        return jdbc.query("SELECT predicted_label, confidence FROM intake_line_scans WHERE farm_id=? AND line_id=? AND kind='AI'",
                (r, n) -> new ReadingsTriage.Scan(r.getString(1), r.getBigDecimal(2)), farm, line);
    }

    /** Its signals worked out again; cleared, the line is not recorded any more and its condition is chosen again. */
    public void resignal(UUID farm, UUID line, List<ReadingsTriage.Signal> signals, boolean clear) {
        jdbc.update("""
                UPDATE intake_order_lines SET signals=?::jsonb,
                    healthy=CASE WHEN ? THEN NULL ELSE healthy END,
                    recorded_at=CASE WHEN ? THEN NULL ELSE recorded_at END,
                    recorded_by=CASE WHEN ? THEN NULL ELSE recorded_by END
                WHERE farm_id=? AND id=?
                """, writeSignals(signals), clear, clear, clear, farm, line);
    }

    /** The sides of the cow photographed in its set (V200). */
    public List<String> angles(UUID farm, UUID line) {
        return jdbc.queryForList("SELECT angle FROM intake_line_scans WHERE farm_id=? AND line_id=? AND angle IS NOT NULL",
                String.class, farm, line);
    }

    /** The side of each close-up of its set, one entry a close-up. */
    public List<String> closeUpSides(UUID farm, UUID line) {
        return jdbc.queryForList("SELECT side FROM intake_line_scans WHERE farm_id=? AND line_id=? AND side IS NOT NULL",
                String.class, farm, line);
    }

    /** The close-ups of the set (AI scans), placed or not. */
    public int closeUpCount(UUID farm, UUID line) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM intake_line_scans WHERE farm_id=? AND line_id=? AND kind='AI' AND framed",
                Integer.class, farm, line);
        return n == null ? 0 : n;
    }

    /** An AI close-up of the set, as the AI read it (placed after, when it suspects LSD). */
    public void insertScan(UUID farm, UUID line, UUID id, String objectKey, String mediaType, String label, BigDecimal confidence,
            String model, boolean needsReview, List<String> reasons, LocalDateTime at, UUID actor) {
        jdbc.update("""
                INSERT INTO intake_line_scans(id,farm_id,line_id,kind,object_key,media_type,predicted_label,confidence,model_version,
                    needs_review,reasons,taken_at,taken_by) VALUES (?,?,?,'AI',?,?,?,?,?,?,?::jsonb,?,?)
                """, id, farm, line, objectKey, mediaType, label, confidence, model, needsReview, write(reasons), at, actor);
    }

    /** Where on the cow a close-up the AI suspects was taken (the table refuses it on one read healthy). */
    public void placeScan(UUID farm, UUID id, SkinSet.Pin pin) {
        jdbc.update("UPDATE intake_line_scans SET side=?, pin_x=?, pin_y=? WHERE farm_id=? AND id=?", pin.side(), pin.x(), pin.y(), farm, id);
    }

    /** A plain photo of one side of the cow; a retried request with the same id keeps the first. */
    public void insertPhoto(UUID farm, UUID line, UUID id, String objectKey, String mediaType, String angle, LocalDateTime at,
            UUID actor) {
        jdbc.update("""
                INSERT INTO intake_line_scans(id,farm_id,line_id,kind,object_key,media_type,reasons,angle,taken_at,taken_by)
                VALUES (?,?,?,'PHOTO',?,?,'[]'::jsonb,?,?,?) ON CONFLICT (id) DO NOTHING
                """, id, farm, line, objectKey, mediaType, angle, at, actor);
    }

    public Optional<Scan> scan(UUID farm, UUID id) {
        return scans(farm, "s.id=?", id).values().stream().flatMap(List::stream).findFirst();
    }

    /** The scan's file and the task its intake hangs on. */
    public Optional<Map<String, Object>> scanFile(UUID farm, UUID id) {
        return jdbc.queryForList("""
                SELECT s.id, s.object_key, s.media_type, s.line_id, s.angle, s.framed, o.work_task_id, l.cattle_id FROM intake_line_scans s
                JOIN intake_order_lines l ON l.id=s.line_id JOIN intake_orders o ON o.id=l.order_id
                WHERE s.farm_id=? AND s.id=?
                """, farm, id).stream().findFirst();
    }

    public void deleteScan(UUID farm, UUID id) {
        jdbc.update("DELETE FROM intake_line_scans WHERE farm_id=? AND id=?", farm, id);
    }

    private Map<UUID, List<Scan>> scans(UUID farm, String where, Object arg) {
        return jdbc.query("""
                SELECT s.* FROM intake_line_scans s JOIN intake_order_lines l ON l.id=s.line_id
                WHERE s.farm_id=? AND %s ORDER BY s.taken_at, s.id
                """.formatted(where), (r, n) -> Map.entry(r.getObject("line_id", UUID.class), new Scan(r.getObject("id", UUID.class),
                r.getString("kind"), r.getString("predicted_label"), r.getBigDecimal("confidence"), (Boolean) r.getObject("needs_review"),
                texts(r.getString("reasons")),
                r.getObject("taken_at", LocalDateTime.class), r.getString("angle"), r.getString("side"), r.getBigDecimal("pin_x"),
                r.getBigDecimal("pin_y"))), farm, arg)
                .stream().collect(Collectors.groupingBy(Map.Entry::getKey, java.util.LinkedHashMap::new,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
    }

    /**
     * Lines not recorded yet, recorded lines whose skin set is not whole (a photo of each side, two close-ups, each one the
     * AI suspects placed; the service keeps it on a photographed side), and lines whose tag is still to be read.
     */
    public int[] gaps(UUID farm, UUID task) {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE l.recorded_at IS NULL),
                       count(*) FILTER (WHERE l.recorded_at IS NOT NULL AND (
                           (SELECT count(*) FROM intake_line_scans s WHERE s.line_id=l.id AND s.angle IS NOT NULL) <> 4
                           OR (SELECT count(*) FROM intake_line_scans s WHERE s.line_id=l.id AND s.kind='AI' AND s.framed) <> 2
                           OR EXISTS (SELECT 1 FROM intake_line_scans s WHERE s.line_id=l.id AND s.kind='AI' AND s.framed
                               AND s.predicted_label='LSD' AND s.side IS NULL))),
                       count(*) FILTER (WHERE l.ear_tag_code IS NULL)
                FROM intake_order_lines l JOIN intake_orders o ON o.id=l.order_id WHERE l.farm_id=? AND o.work_task_id=?
                """, (r, n) -> new int[] {r.getInt(1), r.getInt(2), r.getInt(3)}, farm, task);
    }

    public List<Pending> pending(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT l.* FROM intake_order_lines l JOIN intake_orders o ON o.id=l.order_id
                WHERE l.farm_id=? AND o.work_task_id=? ORDER BY l.position
                """, (r, n) -> new Pending(r.getObject("id", UUID.class), r.getInt("position"), r.getString("ear_tag_code"),
                r.getBigDecimal("weight_kg"), r.getBigDecimal("temperature"), Boolean.TRUE.equals(r.getObject("healthy")),
                texts(r.getString("signs")), texts(r.getString("other_signs")), r.getObject("barn_id", UUID.class),
                r.getObject("recorded_at", LocalDateTime.class), r.getObject("recorded_by", UUID.class),
                r.getObject("cattle_id", UUID.class)), farm, task);
    }

    public void admitted(UUID farm, UUID line, UUID cattle) {
        jdbc.update("UPDATE intake_order_lines SET cattle_id=? WHERE farm_id=? AND id=?", cattle, farm, line);
    }

    /** The intake a cow of the herd came in by, when it came by one. */
    public Optional<CattleIntake> forCattle(UUID farm, UUID cattle) {
        return jdbc.query("""
                SELECT l.*, o.work_task_id, o.breed, b.name AS barn_name, i.entry_date,
                       coalesce(m.farm_display_name, u.display_name, u.username) AS recorded_by_name
                FROM intake_order_lines l JOIN intake_orders o ON o.id=l.order_id
                LEFT JOIN barns b ON b.farm_id=l.farm_id AND b.id=l.barn_id
                LEFT JOIN cattle_intake_records i ON i.farm_id=l.farm_id AND i.cattle_id=l.cattle_id
                LEFT JOIN users u ON u.id=l.recorded_by
                LEFT JOIN farm_memberships m ON m.farm_id=l.farm_id AND m.user_id=l.recorded_by
                WHERE l.farm_id=? AND l.cattle_id=?
                """, (r, n) -> new CattleIntake(cattle, r.getObject("work_task_id", UUID.class),
                r.getObject("entry_date", java.time.LocalDate.class), r.getString("breed"), r.getBigDecimal("weight_kg"),
                r.getBigDecimal("temperature"), (Boolean) r.getObject("healthy"), texts(r.getString("signs")),
                texts(r.getString("other_signs")), r.getString("barn_name"), r.getObject("recorded_at", LocalDateTime.class),
                r.getString("recorded_by_name"), scans(farm, "l.id=?", r.getObject("id", UUID.class)).values().stream()
                        .flatMap(List::stream).toList()), farm, cattle).stream().findFirst();
    }

    private List<String> texts(String text) {
        try { return text == null ? List.of() : json.readValue(text, TEXTS); }
        catch (Exception e) { return List.of(); }
    }

    private String writeSignals(List<ReadingsTriage.Signal> signals) {
        try { return json.writeValueAsString(signals); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Cannot encode signals", e); }
    }

    private List<ReadingsTriage.Signal> signals(String text) {
        try { return text == null ? List.of() : json.readValue(text, SIGNALS); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Cannot read signals", e); }
    }

    private String write(List<String> values) {
        try { return json.writeValueAsString(values); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static List<String> list(List<String> values) { return values == null ? List.of() : values; }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
