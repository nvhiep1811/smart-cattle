package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import com.smartcattle.core_service.domain.notifications.api.ReminderNotificationSource;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Operations owns schedule/record authority. No publisher or notification persistence dependency. */
@Repository
public class ReminderNotificationSourceRepository implements ReminderNotificationSource, NotificationResourceAuthority {
    private final JdbcTemplate jdbc;
    private final ZoneId zone;

    public ReminderNotificationSourceRepository(JdbcTemplate jdbc, @Value("${operations.business-zone:Asia/Ho_Chi_Minh}") String zone) {
        this.jdbc = jdbc; this.zone = ZoneId.of(zone);
    }

    private record Candidate(UUID user, UUID member, UUID resource, Code code, LocalDateTime at, boolean dateOnly, boolean replan) {
        Map<String, Object> params() {
            return code == Code.WORK_DUE
                    ? Map.of("scheduledAt", at.toString(), "dateOnly", dateOnly, "replanRequired", replan)
                    : Map.of("scheduledAt", at.toString(), "dateOnly", dateOnly);
        }
    }

    @Override public Set<Code> codes() {
        return Set.of(Code.WORK_DUE, Code.UNASSIGNED_CARE_DUE, Code.UNASSIGNED_FEEDING_DUE, Code.UNASSIGNED_VACCINATION_DUE);
    }

    @Override public List<NotificationEvent> due(UUID farm, LocalDateTime now, LocalDateTime until, Instant auditAt) {
        if (until.isBefore(now) || Duration.between(now, until).compareTo(Duration.ofDays(1)) > 0)
            throw new IllegalArgumentException("Reminder window must be bounded to one day");
        var events = new ArrayList<NotificationEvent>();
        for (var row : candidates(farm, now, until)) {
            // Handoff grace is not an inferred work duration or a change to the business schedule.
            var deadline = row.dateOnly() ? row.at().toLocalDate().plusDays(1).atStartOfDay() : row.at().plusMinutes(1);
            var remaining = Duration.between(now.atZone(zone).toInstant(), deadline.atZone(zone).toInstant());
            if (remaining.isNegative() || remaining.isZero()) continue;
            if (remaining.compareTo(Duration.ofDays(1)) > 0) remaining = Duration.ofDays(1);
            events.add(new NotificationEvent(farm, row.user(), row.member(), row.code(), row.resource(),
                    row.at().toString(), null, row.params(), auditAt.plus(remaining)));
        }
        return List.copyOf(events);
    }

    @Override public boolean isCurrent(NotificationEvent event) {
        if (!codes().contains(event.code()) || event.actorUserId() != null
                || !(event.params().get("scheduledAt") instanceof String scheduledAt)) return false;
        final LocalDateTime at;
        try { at = LocalDateTime.parse(scheduledAt); }
        catch (DateTimeException invalid) { return false; }
        if (!at.toString().equals(event.revision())) return false;
        // Delivery enforces expiry; this query checks the current exact resource/occurrence.
        return candidates(event.farmId(), at, at, event.resourceId(), event.recipientMembershipId()).stream().anyMatch(row -> row.code() == event.code()
                && row.resource().equals(event.resourceId()) && row.user().equals(event.recipientUserId())
                && row.member().equals(event.recipientMembershipId()) && row.params().equals(event.params()));
    }

    private List<Candidate> candidates(UUID farm, LocalDateTime now, LocalDateTime until) {
        return candidates(farm, now, until, null, null);
    }

    private List<Candidate> candidates(UUID farm, LocalDateTime now, LocalDateTime until, UUID resource, UUID member) {
        return jdbc.query("""
                WITH reminder_window AS (
                    SELECT CAST(? AS uuid) farm, CAST(? AS timestamp) starts, CAST(? AS timestamp) ends
                ), candidates AS (
                    SELECT t.id,t.farm_id,'WORK_TASK' resource_type,coalesce(t.planned_starts_at,t.scheduled_at) at,
                        t.vaccination_schedule_id IS NOT NULL AND t.planned_starts_at IS NULL date_only,
                        t.timing_state='REPLAN_REQUIRED' replan,t.assigned_membership_id assignee,
                        COALESCE(sp.helper_membership_ids,'{}') helpers
                    FROM work_tasks t CROSS JOIN reminder_window w
                    LEFT JOIN work_task_specs sp ON sp.farm_id=t.farm_id AND sp.work_task_id=t.id
                    WHERE t.farm_id=w.farm AND t.status IN ('PLANNED','IN_PROGRESS') AND (
                        (t.vaccination_schedule_id IS NOT NULL AND t.planned_starts_at IS NULL AND t.scheduled_at::date BETWEEN w.starts::date AND w.ends::date) OR
                        ((t.vaccination_schedule_id IS NULL OR t.planned_starts_at IS NOT NULL) AND coalesce(t.planned_starts_at,t.scheduled_at) BETWEEN w.starts AND w.ends))
                    UNION ALL
                    SELECT s.id,s.farm_id,'CARE_SCHEDULE',s.scheduled_at,false,false,NULL::uuid,'{}'::uuid[]
                    FROM care_schedules s CROSS JOIN reminder_window w
                    WHERE s.farm_id=w.farm AND s.assigned_membership_id IS NULL
                        AND s.status IN ('PLANNED','IN_PROGRESS') AND s.scheduled_at BETWEEN w.starts AND w.ends
                        AND NOT EXISTS(SELECT 1 FROM care_records r WHERE r.farm_id=s.farm_id AND r.schedule_id=s.id AND r.record_status='ACTIVE')
                    UNION ALL
                    SELECT s.id,s.farm_id,'FEEDING_SCHEDULE',d.day::date+s.scheduled_time,false,false,NULL::uuid,'{}'::uuid[]
                    FROM feeding_schedules s CROSS JOIN reminder_window w
                    CROSS JOIN LATERAL generate_series(w.starts::date::timestamp,w.ends::date::timestamp,interval '1 day') d(day)
                    WHERE s.farm_id=w.farm AND s.assigned_membership_id IS NULL AND s.status IN ('PLANNED','IN_PROGRESS')
                        AND d.day::date>=s.start_date AND (s.end_date IS NULL OR d.day::date<=s.end_date)
                        AND d.day::date+s.scheduled_time BETWEEN w.starts AND w.ends
                        AND NOT EXISTS(SELECT 1 FROM daily_feed_logs r WHERE r.farm_id=s.farm_id AND r.schedule_id=s.id
                            AND r.occurrence_at=d.day::date+s.scheduled_time AND r.status='ACTIVE')
                    UNION ALL
                    SELECT s.id,s.farm_id,'VACCINATION_SCHEDULE',s.scheduled_date+coalesce(p.start_time,'00:00'::time),p.id IS NULL,false,NULL::uuid,'{}'::uuid[]
                    FROM vaccination_schedules s CROSS JOIN reminder_window w
                    LEFT JOIN work_time_plans p ON p.farm_id=s.farm_id AND p.vaccination_schedule_id=s.id
                    WHERE s.farm_id=w.farm AND s.assigned_membership_id IS NULL AND s.status IN ('PLANNED','IN_PROGRESS')
                        AND ((p.id IS NULL AND s.scheduled_date BETWEEN w.starts::date AND w.ends::date)
                            OR (p.id IS NOT NULL AND s.scheduled_date+p.start_time BETWEEN w.starts AND w.ends))
                        AND EXISTS(SELECT 1 FROM vaccination_targets t WHERE t.farm_id=s.farm_id AND t.schedule_id=s.id
                            AND t.selected AND t.status IN ('PENDING','POSTPONED'))
                )
                SELECT c.*,m.id member_id,m.user_id FROM candidates c JOIN farms f ON f.id=c.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships m ON m.farm_id=c.farm_id AND m.status='ACTIVE'
                    AND ((c.resource_type='WORK_TASK' AND (m.id=c.assignee OR m.id=ANY(c.helpers))) OR (c.resource_type<>'WORK_TASK' AND m.farm_role='FARM_OWNER'))
                JOIN users u ON u.id=m.user_id AND u.enabled
                WHERE (?::uuid IS NULL OR c.id=?) AND (?::uuid IS NULL OR m.id=?)
                ORDER BY c.at,c.id,m.id
                """, (row, index) -> new Candidate(row.getObject("user_id", UUID.class), row.getObject("member_id", UUID.class),
                        row.getObject("id", UUID.class), switch (row.getString("resource_type")) {
                            case "WORK_TASK" -> Code.WORK_DUE;
                            case "CARE_SCHEDULE" -> Code.UNASSIGNED_CARE_DUE;
                            case "FEEDING_SCHEDULE" -> Code.UNASSIGNED_FEEDING_DUE;
                            case "VACCINATION_SCHEDULE" -> Code.UNASSIGNED_VACCINATION_DUE;
                            default -> throw new IllegalArgumentException("Unknown reminder resource");
                        }, row.getTimestamp("at").toLocalDateTime(), row.getBoolean("date_only"), row.getBoolean("replan")), farm, now, until, resource, resource, member, member);
    }
}
