package com.smartcattle.core_service.domain.operations.acceptance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Check;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Review;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewEvent;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewItem;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.PendingMove;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Evidence;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AcceptanceRepository {
    private static final TypeReference<List<Evidence>> EVIDENCE = new TypeReference<>() { };
    private static final TypeReference<List<Submitted>> SUBMITTED = new TypeReference<>() { };
    private static final TypeReference<List<Check>> CHECKS = new TypeReference<>() { };
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    private final RowMapper<Spec> spec = (r, n) -> {
        List<Evidence> evidence = read(r, "evidence", EVIDENCE);
        List<Submitted> submitted = read(r, "submitted", SUBMITTED);
        int total = 0, done = 0;
        for (int i = 0; i < evidence.size(); i++) {
            if (evidence.get(i).optional()) continue;
            total++;
            int at = i;
            if (submitted.stream().anyMatch(s -> s.index() == at)) done++;
        }
        var review = new Review(r.getString("review_state"), r.getObject("handed_in_by", UUID.class),
                r.getObject("handed_in_at", LocalDateTime.class), r.getString("decision"), r.getString("decision_note"),
                r.getObject("decided_by", UUID.class),
                r.getTimestamp("decided_at") == null ? null : r.getTimestamp("decided_at").toInstant(),
                r.getObject("redo_due_at", LocalDateTime.class), r.getString("blocked_reason"), r.getString("blocked_note"),
                r.getTimestamp("blocked_at") == null ? null : r.getTimestamp("blocked_at").toInstant(),
                r.getString("late_excuse_reason"), r.getString("late_excuse_note"),
                r.getObject("done_at", LocalDateTime.class), r.getString("done_at_source"));
        return new Spec(r.getObject("work_task_id", UUID.class), r.getString("task_type"), r.getString("review_level"), evidence,
                submitted, r.getObject("submitted_by", UUID.class),
                r.getTimestamp("submitted_at") == null ? null : r.getTimestamp("submitted_at").toInstant(), done, total, review,
                null, r.getObject("plan_date", java.time.LocalDate.class), r.getObject("to_barn_id", UUID.class),
                helpers(r.getArray("helper_membership_ids")), r.getObject("medication_id", UUID.class));
    };

    /** The task's assignee, the keepers sharing it with them, and its status, when it is in the farm. */
    public record TaskRef(UUID assignee, String status, List<UUID> helpers) {
        /** The assignee, or a keeper the work is shared with: either does it, once. */
        public boolean doneBy(UUID member) { return member != null && (member.equals(assignee) || helpers.contains(member)); }
    }

    public Optional<TaskRef> task(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT t.assigned_membership_id, t.status, s.helper_membership_ids FROM work_tasks t
                LEFT JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                WHERE t.farm_id=? AND t.id=?
                """, (r, n) -> new TaskRef(r.getObject(1, UUID.class), r.getString(2), helpers(r.getArray(3))), farm, task)
                .stream().findFirst();
    }

    static List<UUID> helpers(java.sql.Array array) throws java.sql.SQLException {
        if (array == null) return List.of();
        return List.of((UUID[]) array.getArray());
    }

    /** The keepers a task is shared with (its spec must exist). */
    public void setHelpers(UUID farm, UUID task, List<UUID> helpers) {
        jdbc.update("UPDATE work_task_specs SET helper_membership_ids=?::uuid[], updated_at=now() WHERE farm_id=? AND work_task_id=?",
                helpers.toArray(UUID[]::new), farm, task);
    }

    public Optional<Spec> spec(UUID farm, UUID task) {
        return jdbc.query("SELECT * FROM work_task_specs WHERE farm_id=? AND work_task_id=?", spec, farm, task).stream().findFirst();
    }

    /** The specs of these tasks; a worker's (member set) only for the tasks assigned to them. */
    /** The tasks' links (part of, lot); a worker sees only work given to them or that they help with. */
    public List<AcceptanceDtos.WorkLink> links(UUID farm, List<UUID> tasks, UUID member) {
        if (tasks.isEmpty()) return List.of();
        var args = new java.util.ArrayList<Object>(List.of(farm, tasks.toArray(UUID[]::new)));
        String mine = "";
        if (member != null) {
            mine = " AND (t.assigned_membership_id=? OR ?=ANY(coalesce(s.helper_membership_ids, '{}')))";
            args.add(member);
            args.add(member);
        }
        return jdbc.query("""
                SELECT t.id,
                    (SELECT x.work_task_id FROM work_task_targets x WHERE x.farm_id=t.farm_id AND x.readings_task_id=t.id LIMIT 1),
                    COALESCE(s.production_batch_id,
                        (SELECT p.production_batch_id FROM sale_plans p WHERE p.farm_id=t.farm_id AND p.weigh_task_id=t.id),
                        (SELECT min(c.production_batch_id::text)::uuid FROM work_task_targets x
                           JOIN cattle c ON c.farm_id=x.farm_id AND c.id=x.cattle_id
                          WHERE x.farm_id=t.farm_id AND x.work_task_id=t.id
                         HAVING count(DISTINCT c.production_batch_id)=1 AND count(c.production_batch_id)=count(*)),
                        (SELECT c.production_batch_id FROM work_task_readings r JOIN cattle c ON c.farm_id=r.farm_id AND c.id=r.cattle_id
                          WHERE r.farm_id=t.farm_id AND r.work_task_id=t.id LIMIT 1),
                        -- A case's work (Tiêu huỷ) belongs to the lot of the case's cow, so it is listed in that lot's day.
                        (SELECT c.production_batch_id FROM health_cases hc JOIN cattle c ON c.farm_id=hc.farm_id AND c.id=hc.cattle_id
                          WHERE hc.farm_id=t.farm_id AND hc.id=s.case_id)),
                    s.task_type
                FROM work_tasks t LEFT JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                WHERE t.farm_id=? AND t.id = ANY(?)""" + mine,
                (r, n) -> new AcceptanceDtos.WorkLink(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, UUID.class),
                        r.getString(4)),
                args.toArray());
    }

    public List<Spec> specs(UUID farm, List<UUID> tasks, UUID member) {
        if (tasks.isEmpty()) return List.of();
        String marks = String.join(",", tasks.stream().map(t -> "?").toList());
        var args = new java.util.ArrayList<Object>(List.of(farm));
        args.addAll(tasks);
        String mine = "";
        if (member != null) { mine = " AND (t.assigned_membership_id=? OR ?=ANY(s.helper_membership_ids))"; args.add(member); args.add(member); }
        return jdbc.query("SELECT s.* FROM work_task_specs s JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id"
                + " WHERE s.farm_id=? AND s.work_task_id IN (" + marks + ")" + mine, spec, args.toArray());
    }

    public Spec put(UUID farm, UUID task, String type, String level, List<Evidence> evidence) {
        return put(farm, task, type, level, evidence, null);
    }

    public Spec put(UUID farm, UUID task, String type, String level, List<Evidence> evidence, UUID toBarn) {
        return put(farm, task, type, level, evidence, toBarn, null);
    }

    /** medication: the drug a Tiêm phòng / Tẩy giun given on its own names (null for other work). */
    public Spec put(UUID farm, UUID task, String type, String level, List<Evidence> evidence, UUID toBarn, UUID medication) {
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id,farm_id,task_type,review_level,evidence,to_barn_id,medication_id) VALUES (?,?,?,?,?::jsonb,?,?)
                ON CONFLICT (work_task_id) DO UPDATE SET task_type=EXCLUDED.task_type, review_level=EXCLUDED.review_level,
                    evidence=EXCLUDED.evidence, to_barn_id=EXCLUDED.to_barn_id, medication_id=EXCLUDED.medication_id, submitted='[]'::jsonb, submitted_by=NULL, submitted_at=NULL, review_state='OPEN', checks=NULL, suspect=false,
                    handed_in_by=NULL, handed_in_at=NULL, done_at=NULL, done_at_source=NULL, device_skew_ms=NULL, decision=NULL, decision_note=NULL, decided_by=NULL, decided_at=NULL,
                    redo_due_at=NULL, updated_at=now()
                """, task, farm, type, level, write(evidence), toBarn, medication);
        return spec(farm, task).orElseThrow();
    }

    /** Whether the drug is the farm's and in use. */
    public boolean medicationInUse(UUID farm, UUID medication) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM medications WHERE farm_id=? AND id=? AND status='ACTIVE')", Boolean.class, farm, medication));
    }

    /** Whether the barn is the farm's and in use. */
    public boolean barnInUse(UUID farm, UUID barn) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM barns WHERE farm_id=? AND id=? AND status='ACTIVE')", Boolean.class, farm, barn));
    }

    /**
     * Moves handed in and waiting for the owner: the task's named cows (or, walking a case's cow back, the case's), from
     * where the record has them to the task's target barn.
     */
    public List<PendingMove> pendingMoves(UUID farm) {
        return jdbc.query("""
                SELECT s.work_task_id, c.id AS cattle_id, c.code, c.barn_id AS from_barn, fb.name AS from_name,
                    s.to_barn_id, tb.name AS to_name, s.handed_in_at,
                    COALESCE(NULLIF(m.farm_display_name, ''), NULLIF(u.display_name, ''), u.username) AS who
                FROM work_task_specs s
                JOIN work_tasks w ON w.farm_id=s.farm_id AND w.id=s.work_task_id
                JOIN barns tb ON tb.farm_id=s.farm_id AND tb.id=s.to_barn_id
                LEFT JOIN health_cases hc ON hc.farm_id=s.farm_id AND hc.id=s.case_id
                LEFT JOIN work_task_targets tt ON tt.farm_id=s.farm_id AND tt.work_task_id=s.work_task_id
                JOIN cattle c ON c.farm_id=s.farm_id AND c.id=COALESCE(tt.cattle_id, hc.cattle_id) AND c.status='ACTIVE'
                LEFT JOIN barns fb ON fb.farm_id=c.farm_id AND fb.id=c.barn_id
                LEFT JOIN farm_memberships m ON m.id=w.assigned_membership_id LEFT JOIN users u ON u.id=m.user_id
                WHERE s.farm_id=? AND s.task_type='move' AND s.review_state='SUBMITTED'
                  AND c.barn_id IS DISTINCT FROM s.to_barn_id
                ORDER BY s.handed_in_at, c.code
                """, (r, n) -> new PendingMove(r.getObject("work_task_id", UUID.class), r.getObject("cattle_id", UUID.class),
                r.getString("code"), r.getObject("from_barn", UUID.class), r.getString("from_name"),
                r.getObject("to_barn_id", UUID.class), r.getString("to_name"),
                r.getObject("handed_in_at", LocalDateTime.class), r.getString("who")), farm);
    }

    /** The spec of a task handed out from a lot's plan item. */
    public void putPlanned(UUID farm, UUID task, String type, String level, List<Evidence> evidence, UUID batch, LocalDate date, String slot) {
        putPlanned(farm, task, type, level, evidence, batch, date, slot, List.of());
    }

    public void putPlanned(UUID farm, UUID task, String type, String level, List<Evidence> evidence, UUID batch, LocalDate date,
            String slot, List<UUID> helpers) {
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id,farm_id,task_type,review_level,evidence,production_batch_id,plan_date,plan_slot,
                    helper_membership_ids)
                VALUES (?,?,?,?,?::jsonb,?,?,?,?::uuid[])
                """, task, farm, type, level, write(evidence), batch, date, slot, helpers.toArray(UUID[]::new));
    }

    public void putCase(UUID farm, UUID task, String type, String level, List<Evidence> evidence, UUID caseId, LocalDate date, String slot) {
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id,farm_id,task_type,review_level,evidence,case_id,plan_date,plan_slot)
                VALUES (?,?,?,?,?::jsonb,?,?,?)
                """, task, farm, type, level, write(evidence), caseId, date, slot);
    }

    /** Walking a case's recovered cow back to a barn: a move with its target, not an item of any plan day. */
    public void putReturn(UUID farm, UUID task, String level, List<Evidence> evidence, UUID caseId, UUID barn) {
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id,farm_id,task_type,review_level,evidence,case_id,to_barn_id)
                VALUES (?,?,'move',?,?::jsonb,?,?)
                """, task, farm, level, write(evidence), caseId, barn);
    }

    /** A cancelled task gives its plan item back, so it can be handed out again. */
    /**
     * A plan item's hand-out is one command keyed by its lot, day, slot and person (and the task it creates another), so
     * a retry replays it. Work called off because the plan changed is handed out again under the same keys: its receipts
     * go with it, or the new hand-out would replay the cancelled task.
     */
    public void forgetHandOut(UUID farm, UUID task) {
        jdbc.update("""
                DELETE FROM cattle_command_receipts WHERE farm_id=? AND (
                    (route='/care-plans/day/assign' AND response->>'workTaskId'=?)
                    OR (method='POST' AND route='/work-tasks' AND response->>'id'=?))
                """, farm, task.toString(), task.toString());
    }

    public void releasePlanItem(UUID farm, UUID task) {
        jdbc.update("UPDATE work_task_specs SET production_batch_id=NULL, plan_date=NULL, plan_slot=NULL, updated_at=now() WHERE farm_id=? AND work_task_id=?",
                farm, task);
    }

    /**
     * A task for work already done by the person themselves: standalone, theirs, started when it began and open until
     * the owner accepts it. It holds no time on the schedule (UNSCHEDULED): the time has passed.
     */
    public void insertSelfReport(UUID farm, UUID task, UUID actor, UUID member, String title, String description,
            LocalDateTime startedAt, LocalDateTime doneAt) {
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,title,description,scheduled_at,due_at,priority,assigned_membership_id,status,
                    progress_percent,started_at,created_by)
                VALUES (?,?,?,?,?,?,'NORMAL',?,'IN_PROGRESS',0,?,?)
                """, task, farm, title, description, startedAt, doneAt, member, startedAt, actor);
    }

    /** The cow's ear tag, for the title of work about it. */
    public String cattleCode(UUID farm, UUID cattle) {
        return jdbc.query("SELECT code FROM cattle WHERE farm_id=? AND id=?", (r, n) -> r.getString(1), farm, cattle)
                .stream().findFirst().orElse("");
    }

    public Spec submit(UUID farm, UUID task, List<Submitted> submitted, UUID actor) {
        jdbc.update("UPDATE work_task_specs SET submitted=?::jsonb, submitted_by=?, submitted_at=now(), updated_at=now() WHERE farm_id=? AND work_task_id=?",
                write(submitted), actor, farm, task);
        return spec(farm, task).orElseThrow();
    }

    /** The assignee handed the work in (or it was accepted right away when its review is automatic). */
    public Spec handIn(UUID farm, UUID task, UUID actor, LocalDateTime at, String state) {
        return handIn(farm, task, actor, at, new DoneTime.Done(at, DoneTime.SERVER, null, null), state);
    }

    /** As handIn: received at {@code receivedAt} (server), the work done at {@code done}. */
    public Spec handIn(UUID farm, UUID task, UUID actor, LocalDateTime receivedAt, DoneTime.Done done, String state) {
        jdbc.update("""
                UPDATE work_task_specs SET review_state=?, handed_in_by=?, handed_in_at=?, done_at=?, done_at_source=?,
                    device_skew_ms=?, blocked_reason=NULL, blocked_note=NULL, blocked_at=NULL, updated_at=now()
                WHERE farm_id=? AND work_task_id=?
                """, state, actor, receivedAt, done.at(), done.source(), done.skewMs(), farm, task);
        return spec(farm, task).orElseThrow();
    }

    /** When the work was planned to start and its due time (a redo's own due first). */
    public record Times(LocalDateTime plannedStart, LocalDateTime due) {}

    public Times times(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT COALESCE(t.planned_starts_at, t.scheduled_at), COALESCE(s.redo_due_at, t.due_at)
                FROM work_tasks t LEFT JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                WHERE t.farm_id=? AND t.id=?
                """, (r, n) -> new Times(r.getObject(1, LocalDateTime.class), r.getObject(2, LocalDateTime.class)),
                farm, task).stream().findFirst().orElse(new Times(null, null));
    }

    public boolean suspect(UUID farm, UUID task) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT suspect FROM work_task_specs WHERE farm_id=? AND work_task_id=?",
                Boolean.class, farm, task));
    }

    /** What the server checked at hand-in; any FAIL makes the work suspect. */
    public void checks(UUID farm, UUID task, List<Check> checks) {
        boolean suspect = checks.stream().anyMatch(c -> c.result().equals("FAIL"));
        jdbc.update("UPDATE work_task_specs SET checks=?::jsonb, suspect=?, updated_at=now() WHERE farm_id=? AND work_task_id=?",
                write(checks), suspect, farm, task);
    }

    /** The assignee's report that the work cannot be done; handing the task in clears it. */
    public Spec blocked(UUID farm, UUID task, String reason, String note) {
        jdbc.update("""
                UPDATE work_task_specs SET blocked_reason=?, blocked_note=?, blocked_at=now(), updated_at=now()
                WHERE farm_id=? AND work_task_id=?
                """, reason, note, farm, task);
        return spec(farm, task).orElseThrow();
    }

    /** The owner's excuse for the work's lateness, once: false when it already has one. */
    public boolean excuseLate(UUID farm, UUID task, String reason, String note, UUID actor) {
        return jdbc.update("""
                UPDATE work_task_specs SET late_excuse_reason=?, late_excuse_note=?, late_excused_by=?, late_excused_at=now(),
                    updated_at=now()
                WHERE farm_id=? AND work_task_id=? AND late_excused_at IS NULL
                """, reason, note, actor, farm, task) == 1;
    }

    /** The owner's decision; a return can set a new due time for the redo. */
    public Spec decide(UUID farm, UUID task, String state, String decision, String note, UUID actor, LocalDateTime redoDueAt) {
        jdbc.update("""
                UPDATE work_task_specs SET review_state=?, decision=?, decision_note=?, decided_by=?, decided_at=now(),
                    redo_due_at=?, updated_at=now()
                WHERE farm_id=? AND work_task_id=?
                """, state, decision, note, actor, redoDueAt, farm, task);
        return spec(farm, task).orElseThrow();
    }

    public void event(UUID farm, UUID task, String event, UUID actor, String note, List<Submitted> submitted) {
        jdbc.update("""
                INSERT INTO work_task_review_events(id,farm_id,work_task_id,event,actor_id,note,submitted)
                VALUES (?,?,?,?,?,?,?::jsonb)
                """, UUID.randomUUID(), farm, task, event, actor, note, submitted == null ? null : write(submitted));
    }

    public List<ReviewEvent> events(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT event, actor_id, note, submitted, created_at FROM work_task_review_events
                WHERE farm_id=? AND work_task_id=? ORDER BY created_at, id
                """, (r, n) -> new ReviewEvent(r.getString(1), r.getObject(2, UUID.class), r.getString(3),
                r.getString(4) == null ? null : read(r, "submitted", SUBMITTED), r.getTimestamp(5).toInstant()), farm, task);
    }

    /** True when the task was created by a worker's own self-report ("Làm rồi gửi duyệt"). */
    public boolean isSelfReport(UUID farm, UUID task) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM work_task_review_events WHERE farm_id=? AND work_task_id=? AND event='SELF_REPORT')",
                Boolean.class, farm, task));
    }

    /** A task's hand-ins and decisions, oldest first, each with who made it as the farm calls them. */
    public List<AcceptanceDtos.HistoryRow> history(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT e.event, e.note, e.submitted, e.created_at,
                       COALESCE(NULLIF(m.farm_display_name,''), NULLIF(u.display_name,''), u.username) AS actor_name
                FROM work_task_review_events e
                LEFT JOIN users u ON u.id = e.actor_id
                LEFT JOIN farm_memberships m ON m.farm_id = e.farm_id AND m.user_id = e.actor_id
                WHERE e.farm_id=? AND e.work_task_id=? ORDER BY e.created_at, e.id
                """, (r, n) -> new AcceptanceDtos.HistoryRow(r.getString("event"), r.getString("actor_name"), r.getString("note"),
                r.getString("submitted") == null ? null : read(r, "submitted", SUBMITTED), r.getTimestamp("created_at").toInstant()),
                farm, task);
    }

    /** The review queue: tasks in these review states (at most 50). */
    public List<ReviewItem> queue(UUID farm, List<String> states) {
        return queue(farm, states, null);
    }

    /** As queue, {@code include} first when it is in these states (a task opened from a link is never cut off). */
    public List<ReviewItem> queue(UUID farm, List<String> states, UUID include) {
        // Waiting work: the longest waiting first; decided work: the latest decision first.
        String order = (include == null ? "" : "(s.work_task_id = ?) DESC, ")
                + (states.contains("ACCEPTED") ? "s.updated_at DESC, t.id" : "COALESCE(s.handed_in_at, t.scheduled_at), t.id");
        String marks = String.join(",", states.stream().map(s -> "?").toList());
        var args = new java.util.ArrayList<Object>(List.of(farm));
        args.addAll(states);
        if (include != null) args.add(include);
        List<ReviewItem> rows = jdbc.query("""
                SELECT s.*, t.title, t.description, t.assigned_membership_id, t.scheduled_at, t.due_at, t.started_at, t.status,
                       COALESCE(NULLIF(m.farm_display_name,''), NULLIF(u.display_name,''), u.username) AS assignee_name
                FROM work_task_specs s
                JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id
                LEFT JOIN farm_memberships m ON m.id=t.assigned_membership_id
                LEFT JOIN users u ON u.id=m.user_id
                WHERE s.farm_id=? AND t.status <> 'CANCELLED' AND s.review_state IN (""" + marks + ")" + """

                  AND NOT EXISTS (SELECT 1 FROM work_task_targets x WHERE x.farm_id=s.farm_id AND x.readings_task_id=s.work_task_id
                                  AND x.boarded_at IS NOT NULL)
                """ + " ORDER BY " + order + " LIMIT 50", (r, n) -> new ReviewItem(r.getObject("work_task_id", UUID.class), r.getString("title"),
                r.getObject("assigned_membership_id", UUID.class), r.getString("assignee_name"),
                r.getObject("scheduled_at", LocalDateTime.class), r.getObject("due_at", LocalDateTime.class),
                r.getObject("started_at", LocalDateTime.class), r.getString("status"), spec.mapRow(r, n), List.of(),
                r.getString("checks") == null ? List.of() : read(r, "checks", CHECKS), r.getBoolean("suspect"),
                r.getString("description")),
                args.toArray());
        return rows.stream().map(i -> new ReviewItem(i.workTaskId(), i.title(), i.assignedMembershipId(), i.assigneeName(),
                i.scheduledAt(), i.dueAt(), i.startedAt(), i.status(), i.spec(), events(farm, i.workTaskId()), i.checks(),
                i.suspect(), i.description())).toList();
    }

    /** The live (not cancelled) tasks handed out from the plan items of these lots on a date, by lot and slot. */
    public record PlanLink(UUID batch, String slot, UUID task, UUID assignee, String status, List<UUID> helpers,
            String review, long version, String title, LocalDateTime scheduledAt, LocalDateTime startsAt, LocalDateTime endsAt) {}

    public List<PlanLink> planLinks(UUID farm, LocalDate date) {
        return jdbc.query("""
                SELECT s.production_batch_id, s.plan_slot, t.id, t.assigned_membership_id, t.status, s.helper_membership_ids,
                    s.review_state, t.version, t.title, t.scheduled_at, COALESCE(t.planned_starts_at, t.scheduled_at),
                    COALESCE(t.planned_ends_at, t.due_at)
                FROM work_task_specs s JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id
                WHERE s.farm_id=? AND s.plan_date=?
                """, (r, n) -> new PlanLink(r.getObject(1, UUID.class), r.getString(2), r.getObject(3, UUID.class),
                r.getObject(4, UUID.class), r.getString(5), helpers(r.getArray(6)), r.getString(7), r.getLong(8), r.getString(9),
                r.getObject(10, LocalDateTime.class), r.getObject(11, LocalDateTime.class), r.getObject(12, LocalDateTime.class)), farm, date);
    }

    /** A new set of photos for one step of a task, by its uploader. */
    public UUID evidenceSet(UUID farm, UUID task, int index, UUID uploader) {
        UUID set = UUID.randomUUID();
        jdbc.update("INSERT INTO work_task_evidence_files(id,farm_id,work_task_id,evidence_index,uploader_id) VALUES (?,?,?,?,?)",
                set, farm, task, index, uploader);
        return set;
    }

    /** When the task's last photo was taken (corrected phone time), null when none says. */
    public LocalDateTime lastPhotoTakenAt(UUID farm, UUID task) {
        return jdbc.queryForObject("SELECT max(taken_at) FROM work_task_evidence_files WHERE farm_id=? AND work_task_id=?",
                LocalDateTime.class, farm, task);
    }

    /** When a set's photos were taken (the phone's clock, corrected). */
    public void evidenceTakenAt(UUID farm, UUID set, LocalDateTime takenAt) {
        jdbc.update("UPDATE work_task_evidence_files SET taken_at=? WHERE farm_id=? AND id=?", takenAt, farm, set);
    }

    /** A new set of photos of one cow, on a task's photo step (work each cow is photographed for). */
    public UUID cowEvidenceSet(UUID farm, UUID task, int index, UUID uploader, UUID cattle) {
        UUID set = UUID.randomUUID();
        jdbc.update("INSERT INTO work_task_evidence_files(id,farm_id,work_task_id,evidence_index,uploader_id,cattle_id) VALUES (?,?,?,?,?,?)",
                set, farm, task, index, uploader, cattle);
        return set;
    }

    /** Every photo bound to a step so far, oldest first. */
    /** One bound photo of a task: its evidence set, step and cow (on work done cow by cow). */
    public record PhotoLink(UUID set, int index, UUID cattle) {}

    public Optional<PhotoLink> boundPhoto(UUID farm, UUID task, UUID attachment) {
        return jdbc.query("""
                SELECT f.id, f.evidence_index, f.cattle_id FROM work_task_evidence_file_links l
                JOIN work_task_evidence_files f ON f.id=l.evidence_file_id AND f.farm_id=l.farm_id
                WHERE l.farm_id=? AND l.work_task_id=? AND l.attachment_id=?
                """, (r, n) -> new PhotoLink(r.getObject(1, UUID.class), r.getInt(2), r.getObject(3, UUID.class)), farm, task, attachment)
                .stream().findFirst();
    }

    /** A photo off its step. */
    public void unlinkPhoto(UUID farm, UUID task, UUID set, UUID attachment) {
        jdbc.update("DELETE FROM work_task_evidence_file_links WHERE farm_id=? AND work_task_id=? AND evidence_file_id=? AND attachment_id=?",
                farm, task, set, attachment);
    }

    /** A step's photo set with no photo left. */
    public void dropEmptySet(UUID farm, UUID set) {
        jdbc.update("""
                DELETE FROM work_task_evidence_files f WHERE f.farm_id=? AND f.id=?
                  AND NOT EXISTS (SELECT 1 FROM work_task_evidence_file_links l WHERE l.evidence_file_id=f.id)
                """, farm, set);
    }

    /** How many photos a cow still has on a step. */
    public int cowPhotoCount(UUID farm, UUID task, int index, UUID cattle) {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM work_task_evidence_file_links l JOIN work_task_evidence_files f ON f.id=l.evidence_file_id
                WHERE f.farm_id=? AND f.work_task_id=? AND f.evidence_index=? AND f.cattle_id=?
                """, Integer.class, farm, task, index, cattle);
        return n == null ? 0 : n;
    }

    public List<String> stepPhotoIds(UUID farm, UUID task, int index) {
        return jdbc.queryForList("""
                SELECT l.attachment_id::text FROM work_task_evidence_file_links l JOIN work_task_evidence_files f ON f.id=l.evidence_file_id
                WHERE f.farm_id=? AND f.work_task_id=? AND f.evidence_index=? ORDER BY f.created_at, l.position
                """, String.class, farm, task, index);
    }

    /** A bound photo of a task's step; cow: the ear tag of the cow it was taken of, on work done cow by cow. */
    public record BoundPhoto(int index, UUID id, String fileName, String mediaType, long bytes, String state, String cow) {}

    public List<BoundPhoto> boundPhotos(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT f.evidence_index, a.id, a.file_name, a.verified_media_type, a.actual_bytes, a.state, c.code
                FROM work_task_evidence_files f
                JOIN work_task_evidence_file_links l ON l.evidence_file_id=f.id AND l.farm_id=f.farm_id
                JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id
                LEFT JOIN cattle c ON c.id=f.cattle_id AND c.farm_id=f.farm_id
                WHERE f.farm_id=? AND f.work_task_id=? AND a.state='BOUND'
                ORDER BY f.evidence_index, f.created_at, l.position
                """, (r, n) -> new BoundPhoto(r.getInt(1), r.getObject(2, UUID.class), r.getString(3), r.getString(4), r.getLong(5),
                r.getString(6), r.getString(7)), farm, task);
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Task spec is not serialisable", e);
        }
    }

    private <T> T read(ResultSet r, String column, TypeReference<T> type) throws SQLException {
        try {
            return json.readValue(r.getString(column), type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored task spec " + column + " is unreadable", e);
        }
    }
}
