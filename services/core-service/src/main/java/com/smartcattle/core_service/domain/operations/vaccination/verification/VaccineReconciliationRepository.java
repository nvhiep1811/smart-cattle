package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Allocation;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.LotView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Movement;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.MovementKind;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.MovementView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReconciliationLine;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Unit;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Repository
@RequiredArgsConstructor
public class VaccineReconciliationRepository {
    private final JdbcTemplate jdbc;
    private final VaccinationExecutionRepository sessions;
    record LiveAllocation(UUID id, UUID lotId, BigDecimal quantity) {}
    public Optional<LotView> snapshot(UUID farm, UUID session, UUID lot) {
        return jdbc.query("SELECT lot_id AS id,* FROM vaccine_session_lots WHERE farm_id=? AND session_id=? AND lot_id=?",
                (row,index)->VaccineLotRepository.view(row),farm,session,lot).stream().findFirst();
    }
    public void snapshot(UUID farm, SessionView session, LotView lot) {
        jdbc.update("""
                INSERT INTO vaccine_session_lots(farm_id,session_id,lot_id,product_code,lot_number,expiry_date,unit,
                label_dose_reference,dose_definition,opened_at,mixed_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """,farm,session.id(),lot.id(),lot.productCode(),lot.lotNumber(),lot.expiryDate(),lot.unit().name(),
                lot.labelDoseReference(),session.doseDefinition(),lot.openedAt(),lot.mixedAt());
    }
    public UUID movement(UUID farm, SessionView session, UUID actor, Movement request) {
        UUID id=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vaccine_material_movements(id,farm_id,session_id,lot_id,kind,quantity,occurred_at,reason,
                compensates_id,actor_id,session_version) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """,id,farm,session.id(),request.lotId(),request.kind().name(),request.quantity(),request.occurredAt(),
                request.reason(),request.compensatesId(),actor,session.version()+1);
        return id;
    }
    public MovementView movement(UUID farm, UUID session, UUID movement) {
        return jdbc.query("""
                SELECT m.*,EXISTS(SELECT 1 FROM vaccine_material_confirmations c WHERE c.movement_id=m.id) AS confirmed
                FROM vaccine_material_movements m WHERE m.farm_id=? AND m.session_id=? AND m.id=?
                """,(row,index)->movement(row),farm,session,movement).stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    public BigDecimal compensated(UUID farm, UUID session, UUID id) {
        return jdbc.queryForObject("SELECT coalesce(sum(quantity),0) FROM vaccine_material_movements WHERE farm_id=? AND session_id=? AND compensates_id=?",
                BigDecimal.class,farm,session,id);
    }
    public void confirm(UUID farm, SessionView session, UUID movement, UUID actor, String reason) {
        jdbc.update("INSERT INTO vaccine_material_confirmations(id,farm_id,session_id,movement_id,actor_id,reason,session_version) VALUES (?,?,?,?,?,?,?)",
                UUID.randomUUID(),farm,session.id(),movement,actor,reason,session.version()+1);
    }
    public void currentRecord(UUID farm, UUID session, UUID record) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM vaccination_execution_record_links l
                 JOIN vaccination_records r ON r.farm_id=l.farm_id AND r.id=l.record_id
                 WHERE l.farm_id=? AND l.session_id=? AND l.record_id=? AND l.association_kind='CURRENT' AND r.record_status='ACTIVE')
                """,
                Boolean.class,farm,session,record)))throw new OperationsNotFoundException();
    }
    public List<LiveAllocation> liveAllocations(UUID farm, UUID session, UUID record) {
        return jdbc.query("""
                SELECT a.id,a.lot_id,a.quantity FROM vaccine_record_allocations a
                WHERE a.farm_id=? AND a.session_id=? AND a.record_id=? AND a.direction=1
                AND NOT EXISTS(SELECT 1 FROM vaccine_record_allocations r WHERE r.reverses_id=a.id) ORDER BY a.lot_id,a.id
                """,(row,index)->new LiveAllocation(row.getObject(1,UUID.class),row.getObject(2,UUID.class),row.getBigDecimal(3)),farm,session,record);
    }
    public void allocations(UUID farm, SessionView session, UUID actor, UUID record, List<Allocation> allocations, String reason) {
        for(var previous:liveAllocations(farm,session.id(),record))
            allocation(farm,session,actor,record,previous.lotId(),previous.quantity(),-1,previous.id(),reason);
        for(var next:allocations)allocation(farm,session,actor,record,next.lotId(),next.quantity(),1,null,reason);
    }
    private void allocation(UUID farm, SessionView session, UUID actor, UUID record, UUID lot, BigDecimal quantity, int direction, UUID reverses, String reason) {
        jdbc.update("""
                INSERT INTO vaccine_record_allocations(id,farm_id,session_id,record_id,lot_id,quantity,direction,
                reverses_id,reason,actor_id,session_version) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """,UUID.randomUUID(),farm,session.id(),record,lot,quantity,direction,reverses,reason,actor,session.version()+1);
    }
    public SessionView advance(UUID farm, SessionView session, UUID actor, String kind, UUID record, String reason) {
        available(jdbc.update("UPDATE vaccination_execution_sessions SET version=version+1,updated_at=clock_timestamp() WHERE farm_id=? AND id=? AND version=?",
                farm,session.id(),session.version())==1,"Session version changed");
        sessions.event(farm,session.id(),actor,session.version()+1,kind,record,reason);
        return sessions.get(farm,session.id(),false);
    }
    public List<ReconciliationLine> reconcile(UUID farm, UUID session) {
        return jdbc.query("""
                WITH effective AS (
                  SELECT m.lot_id,CASE WHEN m.kind='COMPENSATION' THEN original.kind ELSE m.kind END AS kind,
                    CASE WHEN m.kind='COMPENSATION' THEN -m.quantity ELSE m.quantity END AS quantity
                  FROM vaccine_material_movements m LEFT JOIN vaccine_material_movements original ON original.id=m.compensates_id
                  WHERE m.farm_id=? AND m.session_id=?
                ), movements AS (
                  SELECT lot_id,coalesce(sum(quantity) FILTER(WHERE kind='ISSUE'),0) AS issued,
                    coalesce(sum(quantity) FILTER(WHERE kind='RETURN_USABLE'),0) AS returned,
                    coalesce(sum(quantity) FILTER(WHERE kind='DISCARD'),0) AS discarded,
                    coalesce(sum(quantity) FILTER(WHERE kind='WASTE'),0) AS waste FROM effective GROUP BY lot_id
                ), allocations AS (
                  SELECT lot_id,sum(quantity*direction) AS used FROM vaccine_record_allocations
                  WHERE farm_id=? AND session_id=? GROUP BY lot_id
                )
                SELECT l.lot_id,l.unit,coalesce(m.issued,0) AS issued,coalesce(a.used,0) AS used,
                  coalesce(m.returned,0) AS returned,coalesce(m.discarded,0) AS discarded,coalesce(m.waste,0) AS waste
                FROM vaccine_session_lots l LEFT JOIN movements m ON m.lot_id=l.lot_id LEFT JOIN allocations a ON a.lot_id=l.lot_id
                WHERE l.farm_id=? AND l.session_id=? ORDER BY l.lot_id
                """,(row,index)->{
                    var issued=row.getBigDecimal("issued");var used=row.getBigDecimal("used");var returned=row.getBigDecimal("returned");
                    var discarded=row.getBigDecimal("discarded");var waste=row.getBigDecimal("waste");
                    return new ReconciliationLine(row.getObject("lot_id",UUID.class),Unit.valueOf(row.getString("unit")),issued,used,returned,discarded,waste,
                            issued.subtract(used).subtract(returned).subtract(discarded).subtract(waste));
                },farm,session,farm,session,farm,session);
    }
    public PageResponse<MovementView> movements(UUID farm, UUID session, int page, int size) {
        PageResponse.validate(page,size);
        long count=jdbc.queryForObject("SELECT count(*) FROM vaccine_material_movements WHERE farm_id=? AND session_id=?",Long.class,farm,session);
        return PageResponse.of(jdbc.query("""
                SELECT m.*,EXISTS(SELECT 1 FROM vaccine_material_confirmations c WHERE c.movement_id=m.id) AS confirmed
                FROM vaccine_material_movements m WHERE m.farm_id=? AND m.session_id=? ORDER BY m.session_version,m.id LIMIT ? OFFSET ?
                """,(row,index)->movement(row),farm,session,size,(long)page*size),page,size,count);
    }
    private static MovementView movement(ResultSet row) throws SQLException {
        return new MovementView(row.getObject("id",UUID.class),row.getObject("lot_id",UUID.class),MovementKind.valueOf(row.getString("kind")),
                row.getBigDecimal("quantity"),row.getObject("occurred_at",LocalDateTime.class),row.getString("reason"),row.getObject("compensates_id",UUID.class),
                row.getObject("actor_id",UUID.class),row.getLong("session_version"),row.getTimestamp("recorded_at").toInstant(),row.getBoolean("confirmed"));
    }
}
