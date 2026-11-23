package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.domain.farm.dto.WorkScheduleDtos.Break;
import com.smartcattle.core_service.domain.farm.dto.WorkScheduleDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.farm.dto.WorkScheduleDtos.WorkSchedule;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class WorkScheduleRepository {
    private final JdbcTemplate jdbc;

    public Optional<WorkSchedule> find(UUID farmId) {
        var breaks = jdbc.query("SELECT starts_at, ends_at FROM farm_work_breaks WHERE farm_id=? ORDER BY starts_at",
                (r, n) -> new Break(r.getObject("starts_at", LocalTime.class), r.getObject("ends_at", LocalTime.class)),
                farmId);
        return jdbc.query("SELECT starts_at, ends_at, updated_by, updated_at FROM farm_work_schedules WHERE farm_id=?",
                (r, n) -> new WorkSchedule(r.getObject("starts_at", LocalTime.class),
                        r.getObject("ends_at", LocalTime.class), breaks, r.getObject("updated_by", UUID.class),
                        r.getTimestamp("updated_at").toInstant()), farmId).stream().findFirst();
    }

    /** Replaces the schedule and its breaks as one unit; the caller holds the farm lock. */
    public void replace(UUID farmId, ScheduleRequest schedule, UUID actorId, Instant at) {
        jdbc.update("""
                INSERT INTO farm_work_schedules (farm_id, starts_at, ends_at, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (farm_id) DO UPDATE SET starts_at=EXCLUDED.starts_at, ends_at=EXCLUDED.ends_at,
                    updated_by=EXCLUDED.updated_by, updated_at=EXCLUDED.updated_at
                """, farmId, schedule.startsAt(), schedule.endsAt(), actorId, Timestamp.from(at));
        jdbc.update("DELETE FROM farm_work_breaks WHERE farm_id=?", farmId);
        jdbc.batchUpdate("INSERT INTO farm_work_breaks (farm_id, starts_at, ends_at) VALUES (?, ?, ?)",
                schedule.breaks(), schedule.breaks().size(), (ps, b) -> {
                    ps.setObject(1, farmId);
                    ps.setObject(2, b.startsAt());
                    ps.setObject(3, b.endsAt());
                });
    }
}
