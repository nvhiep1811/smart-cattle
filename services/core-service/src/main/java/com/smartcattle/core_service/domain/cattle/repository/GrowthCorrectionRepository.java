package com.smartcattle.core_service.domain.cattle.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.Correction;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.Values;
import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
@RequiredArgsConstructor
public class GrowthCorrectionRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public record State(UUID farmId, UUID cattleId, UUID growthId, String status, LocalDate entryDate,
            Values values, UUID createdBy, Instant createdAt, Instant updatedAt, long version) { }

    public State get(UUID farmId, UUID cattleId, UUID growthId) {
        return jdbc.query("""
                SELECT g.*,c.status,i.entry_date FROM growth_records g
                JOIN cattle c ON c.farm_id=g.farm_id AND c.id=g.cattle_id
                JOIN cattle_intake_records i ON i.farm_id=g.farm_id AND i.cattle_id=g.cattle_id
                WHERE g.farm_id=? AND g.cattle_id=? AND g.id=? AND c.deleted_at IS NULL
                """, (r,n) -> new State(farmId,cattleId,growthId,r.getString("status"),r.getObject("entry_date",LocalDate.class),
                new Values(r.getObject("measured_at",LocalDateTime.class),r.getBigDecimal("weight_kg"),r.getString("note")),
                r.getObject("created_by",UUID.class),r.getTimestamp("created_at").toInstant(),
                r.getTimestamp("updated_at").toInstant(),r.getLong("version")),farmId,cattleId,growthId)
                .stream().findFirst().orElseThrow(CattleNotFoundException::new);
    }
    public String currentRole(UUID farmId, UUID actorId) {
        return jdbc.query("""
                SELECT m.farm_role FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true
                """,(r,n)->r.getString(1),farmId,actorId).stream().findFirst()
                .orElseThrow(()->new AppException(ErrorCode.FORBIDDEN));
    }
    public int update(State before, Values after, Instant correctedAt) {
        return jdbc.update("""
                UPDATE growth_records SET measured_at=?,weight_kg=?,note=?,updated_at=?,version=version+1
                WHERE farm_id=? AND cattle_id=? AND id=? AND version=?
                """,after.measuredAt(),after.weightKg(),after.note(),Timestamp.from(correctedAt),
                before.farmId(),before.cattleId(),before.growthId(),before.version());
    }
    public void insertCorrection(UUID actorId, String reason, Instant correctedAt, State before, State after) {
        jdbc.update("""
                INSERT INTO growth_record_corrections(id,farm_id,cattle_id,growth_record_id,previous_version,version,
                    actor_id,reason,corrected_at,before_values,after_values) VALUES(?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb)
                """,UUID.randomUUID(),before.farmId(),before.cattleId(),before.growthId(),before.version(),after.version(),
                actorId,reason,Timestamp.from(correctedAt),json.writeValueAsString(before.values()),json.writeValueAsString(after.values()));
    }
    public PageResponse<Correction> corrections(UUID farmId, UUID cattleId, UUID growthId, int page, int size) {
        long count=jdbc.queryForObject("SELECT count(*) FROM growth_record_corrections WHERE farm_id=? AND cattle_id=? AND growth_record_id=?",
                Long.class,farmId,cattleId,growthId);
        var items=jdbc.query("""
                SELECT * FROM growth_record_corrections WHERE farm_id=? AND cattle_id=? AND growth_record_id=?
                ORDER BY version DESC LIMIT ? OFFSET ?
                """,(r,n)->new Correction(r.getObject("id",UUID.class),growthId,r.getLong("previous_version"),r.getLong("version"),
                r.getObject("actor_id",UUID.class),r.getString("reason"),r.getTimestamp("corrected_at").toInstant(),
                json.readValue(r.getString("before_values"),Values.class),json.readValue(r.getString("after_values"),Values.class)),
                farmId,cattleId,growthId,size,(long)page*size);
        return PageResponse.of(items,page,size,count);
    }
}
