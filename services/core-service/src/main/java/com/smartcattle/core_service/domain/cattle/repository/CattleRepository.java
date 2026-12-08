package com.smartcattle.core_service.domain.cattle.repository;

import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.*;
import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;
import java.sql.*;
import java.time.*;
import java.util.*;

@Repository
@RequiredArgsConstructor
public class CattleRepository {
    private final JdbcTemplate jdbc;
    private static final String SELECT = """
            SELECT c.*, i.source,i.entry_date,i.purchase_price,i.initial_weight_kg,i.initial_health_status
            FROM cattle c JOIN cattle_intake_records i ON i.farm_id=c.farm_id AND i.cattle_id=c.id
            """;
    private final RowMapper<CattleResponse> mapper = (r,n) -> new CattleResponse(
            r.getObject("id",UUID.class), r.getObject("farm_id",UUID.class),r.getString("code"),r.getString("breed"),
            Sex.valueOf(r.getString("sex")),r.getObject("birth_date",LocalDate.class),(Integer)r.getObject("estimated_age_months"),
            Status.valueOf(r.getString("status")),r.getObject("barn_id",UUID.class),r.getObject("production_batch_id",UUID.class),
            r.getString("note"),r.getString("source"),r.getObject("entry_date",LocalDate.class),r.getBigDecimal("purchase_price"),
            r.getBigDecimal("initial_weight_kg"),r.getString("initial_health_status"),instant(r,"created_at"),
            instant(r,"updated_at"),instant(r,"deleted_at"));

    public static Instant instant(ResultSet r, String column) throws SQLException {
        Timestamp t = r.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
    public CattleResponse get(UUID farm, UUID id) {
        return jdbc.query(SELECT + " WHERE c.farm_id=? AND c.id=? AND c.deleted_at IS NULL", mapper, farm,id)
                .stream().findFirst().orElseThrow(CattleNotFoundException::new);
    }
    /** Farm-scoped barn state for movement validation under the farm write lock. */
    public record MovementDestination(boolean active, boolean isolation, int capacity, long occupancy, UUID lotId,
            boolean intakePending) { }

    public Optional<MovementDestination> movementDestination(UUID farm, UUID barn) {
        return jdbc.query("""
                SELECT b.status='ACTIVE' AS active, b.purpose='ISOLATION' AS isolation, b.capacity, p.id AS lot_id,
                  EXISTS(SELECT 1 FROM pending_intake_barns i WHERE i.farm_id=b.farm_id AND i.barn_id=b.id) AS intake_pending,
                  (SELECT count(*) FROM cattle c WHERE c.farm_id=b.farm_id AND c.barn_id=b.id
                    AND c.status='ACTIVE' AND c.deleted_at IS NULL) AS occupancy
                FROM barns b
                LEFT JOIN lot_barns lb ON lb.farm_id=b.farm_id AND lb.barn_id=b.id
                LEFT JOIN production_batches p ON p.farm_id=lb.farm_id AND p.id=lb.production_batch_id AND p.status='ACTIVE'
                WHERE b.farm_id=? AND b.id=?
                """, (row, index) -> new MovementDestination(row.getBoolean("active"), row.getBoolean("isolation"),
                row.getInt("capacity"), row.getLong("occupancy"), row.getObject("lot_id", UUID.class),
                row.getBoolean("intake_pending")), farm, barn).stream().findFirst();
    }


    public PageResponse<CattleResponse> list(UUID farm, CattleFilter f, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE c.farm_id=? AND c.deleted_at IS NULL");
        List<Object> args = new ArrayList<>(); args.add(farm);
        equal(where,args,"c.code",f.code()); equal(where,args,"c.barn_id",f.barnId());
        equal(where,args,"c.production_batch_id",f.productionBatchId());
        equal(where,args,"c.status",f.status()==null?null:f.status().name()); equal(where,args,"c.breed",f.breed());
        if(f.search()!=null) { where.append(" AND (c.code ILIKE ? ESCAPE '!' OR c.breed ILIKE ? ESCAPE '!')");
            String pattern="%"+f.search().replace("!","!!").replace("%","!%").replace("_","!_")+"%";
            args.add(pattern); args.add(pattern);
        }
        String age = "(extract(year from age(current_date,coalesce(c.birth_date,(i.entry_date - make_interval(months=>c.estimated_age_months))::date)))*12"
                + "+extract(month from age(current_date,coalesce(c.birth_date,(i.entry_date - make_interval(months=>c.estimated_age_months))::date))))";
        if(f.minAgeMonths()!=null) { where.append(" AND ").append(age).append(" >= ?"); args.add(f.minAgeMonths()); }
        if(f.maxAgeMonths()!=null) { where.append(" AND ").append(age).append(" <= ?"); args.add(f.maxAgeMonths()); }
        long total=jdbc.queryForObject("SELECT count(*) FROM ("+SELECT+where+") q",Long.class,args.toArray());
        args.add(size); args.add((long)page*size);
        return PageResponse.of(jdbc.query(SELECT+where+" ORDER BY c.created_at,c.id LIMIT ? OFFSET ?",mapper,args.toArray()),page,size,total);
    }
    private static void equal(StringBuilder sql,List<Object> args,String column,Object value) {
        if(value!=null) { sql.append(" AND ").append(column).append("=?"); args.add(value); }
    }
    public void insert(UUID farm, UUID id, UUID user, CreateCattleRequest r, Integer slot) {
        jdbc.update("""
                INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,estimated_age_months,barn_id,production_batch_id,note,slot_no)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """,id,farm,r.code().trim(),r.breed().trim(),r.sex().name(),r.birthDate(),r.estimatedAgeMonths(),
                r.barnId(),r.productionBatchId(),r.note(),slot);
        jdbc.update("""
                INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by)
                VALUES (?,?,?,?,?,?,?,?,?)
                """,UUID.randomUUID(),farm,id,r.source().trim(),r.entryDate(),r.purchasePrice(),r.initialWeightKg(),r.initialHealthStatus().trim(),user);
    }
    public void update(UUID farm, UUID id, String code, String breed, Sex sex, LocalDate birth, Integer age, UUID batch, String note) {
        jdbc.update("""
                UPDATE cattle SET code=?,breed=?,sex=?,birth_date=?,estimated_age_months=?,production_batch_id=?,note=?,updated_at=now()
                WHERE farm_id=? AND id=?
                """,code,breed,sex.name(),birth,age,batch,note,farm,id);
    }
    public boolean hasOperations(UUID farm, UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM growth_records WHERE farm_id=? AND cattle_id=?)
                OR EXISTS(SELECT 1 FROM cattle_movement_records WHERE farm_id=? AND cattle_id=?)
                OR EXISTS(SELECT 1 FROM cattle c WHERE c.farm_id=? AND c.id=? AND (
                    EXISTS(SELECT 1 FROM care_schedules s WHERE s.farm_id=c.farm_id AND (s.cattle_id=c.id OR s.barn_id=c.barn_id))
                    OR EXISTS(SELECT 1 FROM care_records r WHERE r.farm_id=c.farm_id AND (r.cattle_id=c.id OR r.barn_id=c.barn_id))
                    OR EXISTS(SELECT 1 FROM health_records h WHERE h.farm_id=c.farm_id AND h.cattle_id=c.id)
                    OR EXISTS(SELECT 1 FROM treatment_records t WHERE t.farm_id=c.farm_id AND t.cattle_id=c.id)
                    OR EXISTS(SELECT 1 FROM diagnosis_records d WHERE d.farm_id=c.farm_id AND d.cattle_id=c.id)
                    OR EXISTS(SELECT 1 FROM expense_records e WHERE e.farm_id=c.farm_id AND e.cattle_id=c.id
                        AND e.source_type IS DISTINCT FROM 'INTAKE')
                    OR EXISTS(SELECT 1 FROM vaccination_targets t WHERE t.farm_id=c.farm_id AND t.cattle_id=c.id)
                    OR EXISTS(SELECT 1 FROM vaccination_records v WHERE v.farm_id=c.farm_id AND v.cattle_id=c.id)
                    OR EXISTS(SELECT 1 FROM daily_feed_logs l WHERE l.farm_id=c.farm_id
                        AND (l.barn_id=c.barn_id OR l.production_batch_id=c.production_batch_id))))
                """,Boolean.class,farm,id,farm,id,farm,id));
    }
    public void delete(UUID farm,UUID id) {
        jdbc.update("UPDATE cattle SET deleted_at=now(),updated_at=now() WHERE farm_id=? AND id=?",farm,id);
    }
    /** Active animals standing in a barn whose lot is not this one. */
    public java.util.List<UUID> outsideLot(UUID farm,UUID barn,UUID lot) {
        return jdbc.queryForList("""
                SELECT id FROM cattle WHERE farm_id=? AND barn_id=? AND status='ACTIVE' AND deleted_at IS NULL
                  AND production_batch_id IS DISTINCT FROM ? ORDER BY id
                """,UUID.class,farm,barn,lot);
    }
    public void setLot(UUID farm,UUID id,UUID lot) {
        jdbc.update("UPDATE cattle SET production_batch_id=?,updated_at=now() WHERE farm_id=? AND id=?",lot,farm,id);
    }
    public void audit(UUID farm,UUID id,UUID user,String action) {
        jdbc.update("INSERT INTO cattle_audit_logs(id,farm_id,cattle_id,actor_id,action) VALUES (?,?,?,?,?)",UUID.randomUUID(),farm,id,user,action);
    }
    public MovementResponse move(UUID farm,UUID id,UUID user,UUID from,MovementRequest r,Integer slot) {
        UUID movement=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO cattle_movement_records(id,farm_id,cattle_id,from_barn_id,to_barn_id,moved_at,reason,created_by,to_slot_no)
                VALUES (?,?,?,?,?,?,?,?,?)
                """,movement,farm,id,from,r.toBarnId(),r.movedAt(),r.reason().trim(),user,slot);
        jdbc.update("UPDATE cattle SET barn_id=?,slot_no=?,updated_at=now() WHERE farm_id=? AND id=?",r.toBarnId(),slot,farm,id);
        return jdbc.query("SELECT * FROM cattle_movement_records WHERE farm_id=? AND id=?",movementMapper,farm,movement).getFirst();
    }
    public LocalDateTime lastMovement(UUID farm,UUID id) {
        return jdbc.queryForObject("SELECT max(moved_at) FROM cattle_movement_records WHERE farm_id=? AND cattle_id=?",
                LocalDateTime.class,farm,id);
    }
    public long movementCount(UUID farm, UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM cattle_movement_records WHERE farm_id=? AND cattle_id=?",
                Long.class, farm, id);
    }
    private final RowMapper<MovementResponse> movementMapper=(r,n)->new MovementResponse(r.getObject("id",UUID.class),
            r.getObject("cattle_id",UUID.class),r.getObject("from_barn_id",UUID.class),r.getObject("to_barn_id",UUID.class),
            r.getObject("moved_at",LocalDateTime.class),r.getString("reason"),instant(r,"created_at"),r.getObject("to_slot_no",Integer.class));

    // ADG is derived at read time, so backdated measurements also correct their chronological successor.
    // Intake is the first valid measurement. A same-day predecessor deliberately yields NULL.
    private static final String GROWTH_SELECT = """
            SELECT g.*, CASE WHEN g.measured_at::date > p.at::date
                THEN round((g.weight_kg-p.weight)/(g.measured_at::date-p.at::date),6) END adg
            FROM growth_records g
            LEFT JOIN LATERAL (
              SELECT at,weight FROM (
                SELECT x.measured_at at,x.weight_kg weight,1 priority FROM growth_records x
                  WHERE x.farm_id=g.farm_id AND x.cattle_id=g.cattle_id AND x.measured_at<g.measured_at
                UNION ALL
                SELECT i.entry_date::timestamp,i.initial_weight_kg,0 priority FROM cattle_intake_records i
                  WHERE i.farm_id=g.farm_id AND i.cattle_id=g.cattle_id AND i.entry_date::timestamp<=g.measured_at
              ) previous ORDER BY at DESC,priority DESC LIMIT 1
            ) p ON true
            """;
    private final RowMapper<GrowthResponse> growthMapper=(r,n)->new GrowthResponse(r.getObject("id",UUID.class),
            r.getObject("cattle_id",UUID.class),r.getObject("measured_at",LocalDateTime.class),
            r.getBigDecimal("weight_kg"),r.getBigDecimal("adg"),r.getString("note"),instant(r,"created_at"));
    public GrowthResponse growthRecord(UUID farm, UUID cattleId, UUID growthId) {
        return jdbc.query(GROWTH_SELECT + " WHERE g.farm_id=? AND g.cattle_id=? AND g.id=?", growthMapper,
                farm, cattleId, growthId).stream().findFirst().orElseThrow(CattleNotFoundException::new);
    }
    public GrowthResponse addGrowth(UUID farm,UUID id,UUID user,GrowthRequest r) {
        UUID growth=UUID.randomUUID();
        jdbc.update("INSERT INTO growth_records(id,farm_id,cattle_id,measured_at,weight_kg,note,created_by) VALUES (?,?,?,?,?,?,?)",
                growth,farm,id,r.measuredAt(),r.weightKg(),r.note(),user);
        return jdbc.query(GROWTH_SELECT+" WHERE g.farm_id=? AND g.id=?",growthMapper,farm,growth).getFirst();
    }
    public PageResponse<GrowthResponse> growth(UUID farm,UUID id,int page,int size) {
        long total=jdbc.queryForObject("SELECT count(*) FROM growth_records WHERE farm_id=? AND cattle_id=?",Long.class,farm,id);
        return PageResponse.of(jdbc.query(GROWTH_SELECT+" WHERE g.farm_id=? AND g.cattle_id=? ORDER BY g.measured_at,g.id LIMIT ? OFFSET ?",
                growthMapper,farm,id,size,(long)page*size),page,size,total);
    }
    /** Latest growth measurements (measuredAt DESC, id DESC) for Agent/MCP reads; REST ASC order stays unchanged. */
    public PageResponse<GrowthResponse> latestGrowth(UUID farm, UUID id, int page, int size) {
        long total = jdbc.queryForObject("SELECT count(*) FROM growth_records WHERE farm_id=? AND cattle_id=?", Long.class, farm, id);
        return PageResponse.of(jdbc.query(
                        GROWTH_SELECT + " WHERE g.farm_id=? AND g.cattle_id=? ORDER BY g.measured_at DESC,g.id DESC LIMIT ? OFFSET ?",
                        growthMapper, farm, id, size, (long) page * size),
                page, size, total);
    }
    public PageResponse<GrowthResponse> growthReport(UUID farm, UUID cattleId, LocalDate from, LocalDate to,
                                                     int page, int size) {
        String where = """
                WHERE g.farm_id=? AND g.measured_at>=? AND g.measured_at<?
                  AND EXISTS (SELECT 1 FROM cattle c WHERE c.farm_id=g.farm_id
                    AND c.id=g.cattle_id AND c.deleted_at IS NULL)
                """;
        List<Object> args = new ArrayList<>(List.of(farm, from.atStartOfDay(), to.atStartOfDay()));
        if (cattleId != null) {
            where += " AND g.cattle_id=?";
            args.add(cattleId);
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM growth_records g " + where,
                Long.class, args.toArray());
        args.add(size);
        args.add((long) page * size);
        // Apply the period to output rows only; predecessors outside the period remain valid ADG inputs.
        return PageResponse.of(jdbc.query(GROWTH_SELECT + where + " ORDER BY g.measured_at,g.id LIMIT ? OFFSET ?",
                growthMapper, args.toArray()), page, size, total);
    }

    public PageResponse<HistoryResponse> history(UUID farm,UUID id,HistoryType type,int page,int size) {
        String union="""
                SELECT id,'INTAKE' type,entry_date::timestamp occurred_at FROM cattle_intake_records WHERE farm_id=? AND cattle_id=?
                UNION ALL SELECT id,'MOVEMENT',moved_at FROM cattle_movement_records WHERE farm_id=? AND cattle_id=?
                UNION ALL SELECT id,'GROWTH',measured_at FROM growth_records WHERE farm_id=? AND cattle_id=?
                """;
        // Retrieve only the selected page of IDs; map through the explicit response contracts below.
        String where=type==null?"":" WHERE type=?";
        List<Object> args=new ArrayList<>(List.of(farm,id,farm,id,farm,id));
        if(type!=null) args.add(type.name());
        long total=jdbc.queryForObject("SELECT count(*) FROM ("+union+") h"+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        var rows=jdbc.query("SELECT id,type,occurred_at FROM ("+union+") h"+where+" ORDER BY occurred_at,id LIMIT ? OFFSET ?",
                (r,n)->new HistoryResponse(r.getObject("id",UUID.class),HistoryType.valueOf(r.getString("type")),r.getObject("occurred_at",LocalDateTime.class),null),args.toArray());
        var mapped=rows.stream().map(h->new HistoryResponse(h.id(),h.type(),h.occurredAt(),switch(h.type()){
            case INTAKE -> jdbc.query("SELECT * FROM cattle_intake_records WHERE farm_id=? AND id=?", (r,n)->
                    new IntakeResponse(r.getObject("id",UUID.class),r.getObject("cattle_id",UUID.class),
                            r.getString("source"),r.getObject("entry_date",LocalDate.class),r.getBigDecimal("purchase_price"),
                            r.getBigDecimal("initial_weight_kg"),r.getString("initial_health_status"),
                            r.getObject("created_by",UUID.class),instant(r,"created_at")),farm,h.id()).getFirst();
            case MOVEMENT -> jdbc.query("SELECT * FROM cattle_movement_records WHERE farm_id=? AND id=?",movementMapper,farm,h.id()).getFirst();
            case GROWTH -> jdbc.query(GROWTH_SELECT+" WHERE g.farm_id=? AND g.id=?",growthMapper,farm,h.id()).getFirst();
        })).toList();
        return PageResponse.of(mapped,page,size,total);
    }
}
