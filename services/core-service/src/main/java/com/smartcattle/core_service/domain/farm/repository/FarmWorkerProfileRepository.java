package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Activation;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.BarnRef;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Device;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Emergency;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.EmploymentType;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Gender;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Invitation;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.LeaveReason;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.WorkerProfile;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.State;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Summary;
import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.WorkerView;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Field-staff directory (read model) and the profile rows next to each FIELD_WORKER membership. */
@Repository
@RequiredArgsConstructor
public class FarmWorkerProfileRepository {
    private static final String DIRECTORY = """
            SELECT m.id, m.farm_id, m.user_id, u.username, u.email, u.display_name, m.status, m.version, m.created_at,
                   m.farm_display_name, u.enabled, u.email_verified,
                   p.employee_code, p.phone, p.gender, p.birth_date, p.employment_type, p.start_date, p.end_date,
                   p.emergency_name, p.emergency_relation, p.emergency_phone, p.left_on, p.leave_reason, p.leave_note,
                   i.channel AS invitation_channel, i.token_expires_at AS invitation_expires_at,
                   (SELECT max(d.last_sync_at) FROM sync_devices d WHERE d.farm_membership_id=m.id) AS last_sync_at
            FROM farm_memberships m
            JOIN users u ON u.id=m.user_id
            LEFT JOIN farm_worker_profiles p ON p.membership_id=m.id
            LEFT JOIN farm_worker_invitations i ON i.membership_id=m.id AND i.status='PENDING'
            WHERE m.farm_id=? AND m.farm_role='FIELD_WORKER'
            """;

    private final JdbcTemplate jdbc;

    public record EmploymentSnapshot(String employeeCode, String employmentType, LocalDate startDate,
                                     LocalDate endDate, LocalDate leftOn, String leaveReason, String leaveNote) { }

    public EmploymentSnapshot employmentSnapshot(UUID membershipId) {
        return jdbc.queryForObject("SELECT * FROM farm_worker_profiles WHERE membership_id=?", (r, n) ->
                new EmploymentSnapshot(r.getString("employee_code"), r.getString("employment_type"),
                        localDate(r, "start_date"), localDate(r, "end_date"), localDate(r, "left_on"),
                        r.getString("leave_reason"), r.getString("leave_note")), membershipId);
    }

    public void startEmploymentPeriod(UUID membershipId, EmploymentType type, LocalDate start, LocalDate end) {
        jdbc.update("""
                UPDATE farm_worker_profiles SET employment_type=?,start_date=?,end_date=?,
                    left_on=NULL,leave_reason=NULL,leave_note=NULL,updated_at=now() WHERE membership_id=?
                """, type.name(), date(start), date(end), membershipId);
    }

    public List<WorkerView> page(UUID farmId, int page, int size, Instant now) {
        List<Row> rows = jdbc.query(DIRECTORY + " ORDER BY m.created_at DESC, m.id DESC LIMIT ? OFFSET ?",
                this::row, farmId, size, (long) page * size);
        return views(farmId, rows, now);
    }

    public long count(UUID farmId) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM farm_memberships WHERE farm_id=? AND farm_role='FIELD_WORKER'
                """, Long.class, farmId);
    }

    public Optional<WorkerView> find(UUID farmId, UUID membershipId, Instant now) {
        List<Row> rows = jdbc.query(DIRECTORY + " AND m.id=?", this::row, farmId, membershipId);
        return views(farmId, rows, now).stream().findFirst();
    }

    /** Caller holds the farm lock, so two creations cannot take the same number. */
    public String nextEmployeeCode(UUID farmId) {
        Integer next = jdbc.queryForObject("""
                SELECT coalesce(max(substring(employee_code FROM 4)::int), 0) + 1 FROM farm_worker_profiles
                WHERE farm_id=? AND employee_code ~ '^NV-[0-9]+$'
                """, Integer.class, farmId);
        return "NV-" + String.format("%03d", next);
    }

    public boolean exists(UUID membershipId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM farm_worker_profiles WHERE membership_id=?)", Boolean.class, membershipId));
    }

    public boolean phoneTaken(UUID farmId, String phone, UUID exceptMembership) {
        if (phone == null) return false;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_worker_profiles WHERE farm_id=? AND phone=? AND membership_id<>?)
                """, Boolean.class, farmId, phone, exceptMembership == null ? new UUID(0, 0) : exceptMembership));
    }

    public void insert(UUID farmId, UUID membershipId, String employeeCode, WorkerProfile p) {
        jdbc.update("""
                INSERT INTO farm_worker_profiles(membership_id,farm_id,employee_code,phone,gender,birth_date,
                    employment_type,start_date,end_date,emergency_name,emergency_relation,emergency_phone)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """, membershipId, farmId, employeeCode, p.phone(), name(p.gender()), date(p.birthDate()),
                p.employmentType() == null ? EmploymentType.PERMANENT.name() : p.employmentType().name(),
                date(p.startDate()), date(p.endDate()), p.emergencyName(), p.emergencyRelation(), p.emergencyPhone());
    }

    public void update(UUID membershipId, WorkerProfile p) {
        jdbc.update("""
                UPDATE farm_worker_profiles SET phone=?,gender=?,birth_date=?,employment_type=?,start_date=?,
                    end_date=?,emergency_name=?,emergency_relation=?,emergency_phone=?,updated_at=now()
                WHERE membership_id=?
                """, p.phone(), name(p.gender()), date(p.birthDate()),
                p.employmentType() == null ? EmploymentType.PERMANENT.name() : p.employmentType().name(),
                date(p.startDate()), date(p.endDate()), p.emergencyName(), p.emergencyRelation(), p.emergencyPhone(),
                membershipId);
    }

    public void markLeft(UUID membershipId, LocalDate leftOn, LeaveReason reason, String note) {
        jdbc.update("""
                UPDATE farm_worker_profiles SET left_on=?,leave_reason=?,leave_note=?,updated_at=now()
                WHERE membership_id=?
                """, Date.valueOf(leftOn), reason.name(), note, membershipId);
    }

    public boolean hasLeft(UUID membershipId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_worker_profiles WHERE membership_id=? AND left_on IS NOT NULL)
                """, Boolean.class, membershipId));
    }

    /** Returns false when any barn is not one of this farm's barns. */
    public boolean barnsBelongToFarm(UUID farmId, List<UUID> barnIds) {
        if (barnIds.isEmpty()) return true;
        Integer found = jdbc.queryForObject("SELECT count(*) FROM barns WHERE farm_id=? AND id = ANY(?::uuid[])",
                Integer.class, farmId, uuids(barnIds));
        return found != null && found == barnIds.size();
    }

    public void replaceBarns(UUID farmId, UUID membershipId, List<UUID> barnIds) {
        jdbc.update("DELETE FROM farm_worker_barns WHERE farm_id=? AND membership_id=?", farmId, membershipId);
        for (UUID barn : barnIds) {
            jdbc.update("INSERT INTO farm_worker_barns(farm_id,membership_id,barn_id) VALUES (?,?,?)",
                    farmId, membershipId, barn);
        }
    }

    public int revokeDevices(UUID membershipId) {
        return jdbc.update("""
                UPDATE sync_devices SET status='REVOKED',updated_at=CURRENT_TIMESTAMP
                WHERE farm_membership_id=? AND status='ACTIVE'
                """, membershipId);
    }

    /** Open standalone tasks, oldest first, as (id, version). */
    public List<Map.Entry<UUID, Long>> openStandaloneTasks(UUID farmId, UUID membershipId) {
        return jdbc.query("""
                SELECT id,version FROM work_tasks
                WHERE farm_id=? AND assigned_membership_id=? AND source_type='STANDALONE'
                  AND status IN ('PLANNED','IN_PROGRESS')
                  -- Work already handed in stays with its review; the owner decides it as it is.
                  AND NOT EXISTS (SELECT 1 FROM work_task_specs s WHERE s.farm_id=work_tasks.farm_id
                      AND s.work_task_id=work_tasks.id AND s.review_state='SUBMITTED')
                ORDER BY scheduled_at,id
                """, (rs, n) -> Map.entry(rs.getObject(1, UUID.class), rs.getLong(2)), farmId, membershipId);
    }

    public Summary summary(UUID farmId, UUID membershipId, UUID userId, LocalDateTime businessNow) {
        Timestamp since = Timestamp.valueOf(businessNow.minusDays(7));
        Timestamp until = Timestamp.valueOf(businessNow);
        Instant sinceInstant = Instant.now().minusSeconds(7 * 24 * 3600L);
        var tasks = jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE status='COMPLETED' AND completed_at>=?) AS completed,
                       count(*) FILTER (WHERE scheduled_at>=? AND scheduled_at<?) AS assigned,
                       count(*) FILTER (WHERE source_type='STANDALONE' AND status IN ('PLANNED','IN_PROGRESS')) AS open_standalone,
                       count(*) FILTER (WHERE source_type<>'STANDALONE' AND status IN ('PLANNED','IN_PROGRESS')) AS open_scheduled
                FROM work_tasks WHERE farm_id=? AND assigned_membership_id=?
                """, since, since, until, farmId, membershipId);
        Integer health = jdbc.queryForObject("""
                SELECT count(*) FROM health_records WHERE farm_id=? AND created_by=? AND created_at>=?
                """, Integer.class, farmId, userId, Timestamp.from(sinceInstant));
        Integer vaccinations = jdbc.queryForObject("""
                SELECT count(*) FROM vaccination_records WHERE farm_id=? AND created_by=? AND created_at>=?
                """, Integer.class, farmId, userId, Timestamp.from(sinceInstant));
        List<Device> devices = devices(membershipId);
        return new Summary(((Number) tasks.get("completed")).intValue(), ((Number) tasks.get("assigned")).intValue(),
                health == null ? 0 : health, vaccinations == null ? 0 : vaccinations,
                ((Number) tasks.get("open_standalone")).intValue(), ((Number) tasks.get("open_scheduled")).intValue(),
                devices);
    }

    public List<Device> devices(UUID membershipId) {
        return jdbc.query("""
                SELECT id,platform,app_version,status,last_sync_at FROM sync_devices WHERE farm_membership_id=?
                ORDER BY status, last_sync_at DESC NULLS LAST, created_at DESC
                """, (rs, n) -> new Device(rs.getObject("id", UUID.class), rs.getString("platform"),
                rs.getString("app_version"), rs.getString("status"), instant(rs, "last_sync_at")), membershipId);
    }

    private List<WorkerView> views(UUID farmId, List<Row> rows, Instant now) {
        if (rows.isEmpty()) return List.of();
        Map<UUID, List<BarnRef>> barns = new LinkedHashMap<>();
        UUID[] ids = uuids(rows.stream().map(Row::id).toList());
        jdbc.query("""
                SELECT DISTINCT membership_id, id, name
                FROM (
                  SELECT wb.membership_id, b.id, b.name
                  FROM farm_worker_barns wb
                  JOIN barns b ON b.farm_id = wb.farm_id AND b.id = wb.barn_id
                  WHERE wb.farm_id = ? AND wb.membership_id = ANY(?::uuid[])
                  UNION
                  SELECT k.membership_id, b.id, b.name
                  FROM lot_keepers k
                  JOIN farm_memberships fm ON fm.farm_id = k.farm_id AND fm.id = k.membership_id AND fm.status = 'ACTIVE'
                  JOIN production_batches pb ON pb.farm_id = k.farm_id AND pb.id = k.production_batch_id AND pb.status = 'ACTIVE'
                  JOIN lot_barns lb ON lb.farm_id = pb.farm_id AND lb.production_batch_id = pb.id
                  JOIN barns b ON b.farm_id = lb.farm_id AND b.id = lb.barn_id
                  WHERE k.farm_id = ? AND k.membership_id = ANY(?::uuid[]) AND k.to_date IS NULL
                  UNION
                  SELECT k.membership_id, b.id, b.name
                  FROM lot_keepers k
                  JOIN farm_memberships fm ON fm.farm_id = k.farm_id AND fm.id = k.membership_id AND fm.status = 'ACTIVE'
                  JOIN production_batches pb ON pb.farm_id = k.farm_id AND pb.id = k.production_batch_id AND pb.status = 'ACTIVE'
                  JOIN cattle c ON c.farm_id = pb.farm_id AND c.production_batch_id = pb.id
                    AND c.barn_id IS NOT NULL AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
                  JOIN barns b ON b.farm_id = c.farm_id AND b.id = c.barn_id
                  WHERE k.farm_id = ? AND k.membership_id = ANY(?::uuid[]) AND k.to_date IS NULL
                ) assigned
                ORDER BY name
                """, rs -> {
            barns.computeIfAbsent(rs.getObject(1, UUID.class), k -> new ArrayList<>())
                    .add(new BarnRef(rs.getObject(2, UUID.class), rs.getString(3)));
        }, farmId, ids, farmId, ids, farmId, ids);
        return rows.stream().map(r -> r.view(barns.getOrDefault(r.id(), List.of()), now)).toList();
    }

    private static UUID[] uuids(List<UUID> ids) {
        return ids.toArray(UUID[]::new);
    }

    private Row row(ResultSet rs, int n) throws SQLException {
        String channel = rs.getString("invitation_channel");
        return new Row(rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getString("username"), rs.getString("email"),
                rs.getString("display_name"), FarmMembership.Status.valueOf(rs.getString("status")),
                rs.getLong("version"), instant(rs, "created_at"), rs.getString("farm_display_name"),
                rs.getBoolean("enabled"), rs.getBoolean("email_verified"), rs.getString("employee_code"), rs.getString("phone"),
                enumOf(Gender.class, rs.getString("gender")), localDate(rs, "birth_date"),
                enumOf(EmploymentType.class, rs.getString("employment_type")), localDate(rs, "start_date"),
                localDate(rs, "end_date"), rs.getString("emergency_name"), rs.getString("emergency_relation"),
                rs.getString("emergency_phone"), localDate(rs, "left_on"),
                enumOf(LeaveReason.class, rs.getString("leave_reason")), rs.getString("leave_note"),
                channel == null ? null : new Invitation(Activation.valueOf(channel), instant(rs, "invitation_expires_at")),
                instant(rs, "last_sync_at"));
    }

    private record Row(UUID id, UUID farmId, UUID userId, String username, String email, String displayName,
                       FarmMembership.Status status, long version, Instant createdAt, String farmDisplayName,
                       boolean enabled, boolean emailVerified, String employeeCode, String phone, Gender gender, LocalDate birthDate,
                       EmploymentType employmentType, LocalDate startDate, LocalDate endDate, String emergencyName,
                       String emergencyRelation, String emergencyPhone, LocalDate leftOn, LeaveReason leaveReason,
                       String leaveNote, Invitation invitation, Instant lastSyncAt) {
        WorkerView view(List<BarnRef> barns, Instant now) {
            boolean activated = emailVerified;
            State state;
            if (status == FarmMembership.Status.DISABLED) state = leftOn != null ? State.LEFT : State.SUSPENDED;
            else if (!activated) state = invitation != null && invitation.expiresAt().isAfter(now)
                    ? State.INVITED : State.INVITE_EXPIRED;
            else state = enabled ? State.ACTIVE : State.SUSPENDED;
            Emergency emergency = emergencyName == null && emergencyPhone == null && emergencyRelation == null
                    ? null : new Emergency(emergencyName, emergencyRelation, emergencyPhone);
            return new WorkerView(id, farmId, userId, username, email, displayName, FarmRole.FIELD_WORKER, status,
                    !enabled || !emailVerified, version, createdAt, farmDisplayName, state, employeeCode, phone, gender,
                    birthDate, employmentType, startDate, endDate, barns, emergency, invitation, leftOn, leaveReason, leaveNote,
                    lastSyncAt, null);
        }
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static LocalDate localDate(ResultSet rs, String column) throws SQLException {
        Date value = rs.getDate(column);
        return value == null ? null : value.toLocalDate();
    }

    private static Date date(LocalDate value) {
        return value == null ? null : Date.valueOf(value);
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String value) {
        return value == null ? null : Enum.valueOf(type, value);
    }
}
