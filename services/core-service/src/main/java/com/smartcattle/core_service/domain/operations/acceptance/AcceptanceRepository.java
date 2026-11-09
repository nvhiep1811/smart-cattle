package com.smartcattle.core_service.domain.operations.acceptance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Check;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Review;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewEvent;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReviewItem;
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
                r.getTimestamp("blocked_at") == null ? null : r.getTimestamp("blocked_at").toInstant());
        return new Spec(r.getObject("work_task_id", UUID.class), r.getString("task_type"), r.getString("review_level"), evidence,
                submitted, r.getObject("submitted_by", UUID.class),
                r.getTimestamp("submitted_at") == null ? null : r.getTimestamp("submitted_at").toInstant(), done, total, review,
                null, r.getObject("plan_date", java.time.LocalDate.class));
    };

    /** The task's assignee and status, when it is in the farm. */
    public record TaskRef(UUID assignee, String status) {}

    public Optional<TaskRef> task(UUID farm, UUID task) {
        return jdbc.query("SELECT assigned_membership_id, status FROM work_tasks WHERE farm_id=? AND id=?",
                (r, n) -> new TaskRef(r.getObject(1, UUID.class), r.getString(2)), farm, task).stream().findFirst();
    }

    public Optional<Spec> spec(UUID farm, UUID task) {
        return jdbc.query("SELECT * FROM work_task_specs WHERE farm_id=? AND work_task_id=?", spec, farm, task).stream().findFirst();
    }

    /** The specs of these tasks; a worker's (member set) only for the tasks assigned to them. */
    public List<Spec> specs(UUID farm, List<UUID> tasks, UUID member) {
        if (tasks.isEmpty()) return List.of();
        String marks = String.join(",", tasks.stream().map(t -> "?").toList());
        var args = new java.util.ArrayList<Object>(List.of(farm));
        args.addAll(tasks);
        String mine = "";
        if (member != null) { mine = " AND t.assigned_membership_id=?"; args.add(member); }
        return jdbc.query("SELECT s.* FROM work_task_specs s JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id"
                + " WHERE s.farm_id=? AND s.work_task_id IN (" + marks + ")" + mine, spec, args.toArray());
    }

    public Spec put(UUID farm, UUID task, String type, String level, List<Evidence> evidence) {
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id,farm_id,task_type,review_level,evidence) VALUES (?,?,?,?,?::jsonb)
                ON CONFLICT (work_task_id) DO UPDATE SET task_type=EXCLUDED.task_type, review_level=EXCLUDED.review_level,
                    evidence=EXCLUDED.evidence, submitted='[]'::jsonb, submitted_by=NULL, submitted_at=NULL, review_state='OPEN', checks=NULL, suspect=false,
                    handed_in_by=NULL, handed_in_at=NULL, decision=NULL, decision_note=NULL, decided_by=NULL, decided_at=NULL,
                    redo_due_at=NULL, updated_at=now()
                """, task, farm, type, level, write(evidence));
        return spec(farm, task).orElseThrow();
    }

    /** The spec of a task handed out from a lot's plan item. */
    public void putPlanned(UUID farm, UUID task, String type, String level, List<Evidence> evidence, UUID batch, LocalDate date, String slot) {
        jdbc.update("""
                INSERT INTO work_task_specs(work_task_id,farm_id,task_type,review_level,evidence,production_batch_id,plan_date,plan_slot)
                VALUES (?,?,?,?,?::jsonb,?,?,?)
                """, task, farm, type, level, write(evidence), batch, date, slot);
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

    public Spec submit(UUID farm, UUID task, List<Submitted> submitted, UUID actor) {
        jdbc.update("UPDATE work_task_specs SET submitted=?::jsonb, submitted_by=?, submitted_at=now(), updated_at=now() WHERE farm_id=? AND work_task_id=?",
                write(submitted), actor, farm, task);
        return spec(farm, task).orElseThrow();
    }

    /** The assignee handed the work in (or it was accepted right away when its review is automatic). */
    public Spec handIn(UUID farm, UUID task, UUID actor, LocalDateTime at, String state) {
        jdbc.update("""
                UPDATE work_task_specs SET review_state=?, handed_in_by=?, handed_in_at=?, blocked_reason=NULL,
                    blocked_note=NULL, blocked_at=NULL, updated_at=now()
                WHERE farm_id=? AND work_task_id=?
                """, state, actor, at, farm, task);
        return spec(farm, task).orElseThrow();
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

    /** The review queue: tasks in these review states (at most 50). */
    public List<ReviewItem> queue(UUID farm, List<String> states) {
        // Waiting work: the longest waiting first; decided work: the latest decision first.
        String order = states.contains("ACCEPTED") ? "s.updated_at DESC, t.id" : "COALESCE(s.handed_in_at, t.scheduled_at), t.id";
        String marks = String.join(",", states.stream().map(s -> "?").toList());
        var args = new java.util.ArrayList<Object>(List.of(farm));
        args.addAll(states);
        List<ReviewItem> rows = jdbc.query("""
                SELECT s.*, t.title, t.assigned_membership_id, t.scheduled_at, t.due_at, t.started_at, t.status,
                       COALESCE(NULLIF(m.farm_display_name,''), NULLIF(u.display_name,''), u.username) AS assignee_name
                FROM work_task_specs s
                JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id
                LEFT JOIN farm_memberships m ON m.id=t.assigned_membership_id
                LEFT JOIN users u ON u.id=m.user_id
                WHERE s.farm_id=? AND t.status <> 'CANCELLED' AND s.review_state IN (""" + marks + ") ORDER BY " + order + " LIMIT 50", (r, n) -> new ReviewItem(r.getObject("work_task_id", UUID.class), r.getString("title"),
                r.getObject("assigned_membership_id", UUID.class), r.getString("assignee_name"),
                r.getObject("scheduled_at", LocalDateTime.class), r.getObject("due_at", LocalDateTime.class),
                r.getObject("started_at", LocalDateTime.class), r.getString("status"), spec.mapRow(r, n), List.of(),
                r.getString("checks") == null ? List.of() : read(r, "checks", CHECKS), r.getBoolean("suspect")),
                args.toArray());
        return rows.stream().map(i -> new ReviewItem(i.workTaskId(), i.title(), i.assignedMembershipId(), i.assigneeName(),
                i.scheduledAt(), i.dueAt(), i.startedAt(), i.status(), i.spec(), events(farm, i.workTaskId()), i.checks(),
                i.suspect())).toList();
    }

    /** The live (not cancelled) tasks handed out from the plan items of these lots on a date, by lot and slot. */
    public record PlanLink(UUID batch, String slot, UUID task, UUID assignee, String status) {}

    public List<PlanLink> planLinks(UUID farm, LocalDate date) {
        return jdbc.query("""
                SELECT s.production_batch_id, s.plan_slot, t.id, t.assigned_membership_id, t.status
                FROM work_task_specs s JOIN work_tasks t ON t.farm_id=s.farm_id AND t.id=s.work_task_id
                WHERE s.farm_id=? AND s.plan_date=?
                """, (r, n) -> new PlanLink(r.getObject(1, UUID.class), r.getString(2), r.getObject(3, UUID.class),
                r.getObject(4, UUID.class), r.getString(5)), farm, date);
    }

    /** A new set of photos for one step of a task, by its uploader. */
    public UUID evidenceSet(UUID farm, UUID task, int index, UUID uploader) {
        UUID set = UUID.randomUUID();
        jdbc.update("INSERT INTO work_task_evidence_files(id,farm_id,work_task_id,evidence_index,uploader_id) VALUES (?,?,?,?,?)",
                set, farm, task, index, uploader);
        return set;
    }

    /** Every photo bound to a step so far, oldest first. */
    public List<String> stepPhotoIds(UUID farm, UUID task, int index) {
        return jdbc.queryForList("""
                SELECT l.attachment_id::text FROM work_task_evidence_file_links l JOIN work_task_evidence_files f ON f.id=l.evidence_file_id
                WHERE f.farm_id=? AND f.work_task_id=? AND f.evidence_index=? ORDER BY f.created_at, l.position
                """, String.class, farm, task, index);
    }

    /** A bound photo of a task's step. */
    public record BoundPhoto(int index, UUID id, String fileName, String mediaType, long bytes, String state) {}

    public List<BoundPhoto> boundPhotos(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT f.evidence_index, a.id, a.file_name, a.verified_media_type, a.actual_bytes, a.state
                FROM work_task_evidence_files f
                JOIN work_task_evidence_file_links l ON l.evidence_file_id=f.id AND l.farm_id=f.farm_id
                JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id
                WHERE f.farm_id=? AND f.work_task_id=? AND a.state='BOUND'
                ORDER BY f.evidence_index, f.created_at, l.position
                """, (r, n) -> new BoundPhoto(r.getInt(1), r.getObject(2, UUID.class), r.getString(3), r.getString(4), r.getLong(5),
                r.getString(6)), farm, task);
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
