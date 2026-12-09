package com.smartcattle.core_service.domain.catalog.repository;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.*;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.Instant;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class CatalogRepository {
    private final JdbcTemplate jdbc;
    private static final String BARNS = """
            SELECT b.*, p.id AS lot_id,
                EXISTS(SELECT 1 FROM pending_intake_barns i WHERE i.farm_id=b.farm_id AND i.barn_id=b.id) AS intake_pending,
                (SELECT count(*) FROM cattle c WHERE c.farm_id=b.farm_id AND c.barn_id=b.id
                    AND c.status='ACTIVE' AND c.deleted_at IS NULL) AS occupancy
            FROM barns b
            LEFT JOIN lot_barns lb ON lb.farm_id=b.farm_id AND lb.barn_id=b.id
            LEFT JOIN production_batches p ON p.farm_id=lb.farm_id AND p.id=lb.production_batch_id AND p.status='ACTIVE'
            """;
    private final RowMapper<BarnResponse> barnMapper=(r,n)->new BarnResponse(r.getObject("id",UUID.class),r.getObject("farm_id",UUID.class),
            r.getString("name"),r.getInt("capacity"),BarnStatus.valueOf(r.getString("status")),r.getString("description"),
            r.getLong("occupancy"),instant(r,"created_at"),instant(r,"updated_at"),layout(r),
            r.getObject("lot_id",UUID.class),r.getBoolean("intake_pending"));
    /** Reads the V118 setup columns of a barns row. */
    public static BarnLayout layout(ResultSet r) throws SQLException {
        String purpose=r.getString("purpose");
        return new BarnLayout(purpose==null?null:BarnPurpose.valueOf(purpose),BarnLayoutType.valueOf(r.getString("layout_type")),
                r.getBigDecimal("length_m"),r.getBigDecimal("width_m"),
                r.getObject("row_count",Integer.class),r.getObject("slots_per_row",Integer.class));
    }
    /** The barns a running lot stands in, its first barn first. */
    private static final String BARN_IDS="ARRAY(SELECT lb.barn_id FROM lot_barns lb WHERE lb.farm_id=pb.farm_id AND lb.production_batch_id=pb.id"
            +" ORDER BY lb.barn_id IS DISTINCT FROM pb.barn_id,lb.added_at,lb.barn_id) AS barn_ids";
    private static final String LOT_SELECT="SELECT pb.*,"+BARN_IDS+" FROM production_batches pb";
    private static java.util.List<UUID> barnIds(ResultSet r) throws SQLException {
        var array=r.getArray("barn_ids");
        if(array==null) return java.util.List.of();
        return java.util.List.of((UUID[])array.getArray());
    }
    private final RowMapper<BatchResponse> batchMapper=(r,n)->new BatchResponse(r.getObject("id",UUID.class),r.getObject("farm_id",UUID.class),
            r.getString("name"),r.getObject("start_date",LocalDate.class),r.getObject("expected_end_date",LocalDate.class),
            BatchStatus.valueOf(r.getString("status")),r.getString("note"),instant(r,"created_at"),instant(r,"updated_at"),
            r.getObject("barn_id",UUID.class),barnIds(r));
    public BarnResponse barn(UUID farm,UUID id) {
        return jdbc.query(BARNS+" WHERE b.farm_id=? AND b.id=?",barnMapper,farm,id).stream().findFirst()
                .orElseThrow(()->new AppException(ErrorCode.RESOURCE_NOT_FOUND,"Resource not found in selected farm"));
    }
    public BatchResponse batch(UUID farm,UUID id) {
        return jdbc.query(LOT_SELECT+" WHERE pb.farm_id=? AND pb.id=?",batchMapper,farm,id).stream().findFirst()
                .orElseThrow(()->new AppException(ErrorCode.RESOURCE_NOT_FOUND,"Resource not found in selected farm"));
    }
    public Optional<String> displayBarnName(UUID farm, UUID id) {
        return jdbc.query("SELECT name FROM barns WHERE farm_id=? AND id=?",
                (row, index) -> row.getString("name"), farm, id).stream().findFirst();
    }
    public Optional<String> displayBatchName(UUID farm, UUID id) {
        return jdbc.query("SELECT name FROM production_batches WHERE farm_id=? AND id=?",
                (row, index) -> row.getString("name"), farm, id).stream().findFirst();
    }
    public PageResponse<BarnResponse> barns(UUID farm,int page,int size) {
        return PageResponse.of(jdbc.query(BARNS+" WHERE b.farm_id=? ORDER BY b.created_at,b.id LIMIT ? OFFSET ?",barnMapper,farm,size,(long)page*size),
                page,size,jdbc.queryForObject("SELECT count(*) FROM barns WHERE farm_id=?",Long.class,farm));
    }
    public PageResponse<BatchResponse> batches(UUID farm,int page,int size) {
        return PageResponse.of(jdbc.query(LOT_SELECT+" WHERE pb.farm_id=? ORDER BY pb.created_at,pb.id LIMIT ? OFFSET ?",batchMapper,farm,size,(long)page*size),
                page,size,jdbc.queryForObject("SELECT count(*) FROM production_batches WHERE farm_id=?",Long.class,farm));
    }
    public BarnResponse createBarn(UUID farm,String name,int capacity,BarnStatus status,String description,BarnLayout l) {
        UUID id=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO barns(id,farm_id,name,capacity,status,description,purpose,layout_type,length_m,width_m,row_count,slots_per_row)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,id,farm,name.trim(),capacity,status.name(),description,
                l.purpose()==null?null:l.purpose().name(),l.layoutType().name(),l.lengthM(),l.widthM(),l.rowCount(),l.slotsPerRow());
        return barn(farm,id);
    }
    public BarnResponse updateBarn(UUID farm,UUID id,String name,int capacity,BarnStatus status,String description,BarnLayout l) {
        jdbc.update("""
                UPDATE barns SET name=?,capacity=?,status=?,description=?,purpose=?,layout_type=?,length_m=?,width_m=?,
                    row_count=?,slots_per_row=?,updated_at=now() WHERE farm_id=? AND id=?
                """,name,capacity,status.name(),description,l.purpose()==null?null:l.purpose().name(),l.layoutType().name(),
                l.lengthM(),l.widthM(),l.rowCount(),l.slotsPerRow(),farm,id);
        return barn(farm,id);
    }
    /**
     * Whether anything ever pointed at the barn: cattle (also sold, exited or deleted), moves, schedules, logs,
     * expenses, field requests or worker assignments. field_request_cattle.from_barn_id has no foreign key, so it is
     * checked here rather than left to the database.
     */
    public boolean barnInUse(UUID farm,UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM cattle WHERE farm_id=? AND barn_id=?)
                    OR EXISTS(SELECT 1 FROM cattle_movement_records WHERE farm_id=? AND ? IN (from_barn_id,to_barn_id))
                    OR EXISTS(SELECT 1 FROM care_schedules WHERE farm_id=? AND barn_id=?)
                    OR EXISTS(SELECT 1 FROM care_records WHERE farm_id=? AND barn_id=?)
                    OR EXISTS(SELECT 1 FROM feeding_schedules WHERE farm_id=? AND barn_id=?)
                    OR EXISTS(SELECT 1 FROM daily_feed_logs WHERE farm_id=? AND barn_id=?)
                    OR EXISTS(SELECT 1 FROM vaccination_schedules WHERE farm_id=? AND barn_id=?)
                    OR EXISTS(SELECT 1 FROM expense_records WHERE farm_id=? AND barn_id=?)
                    OR EXISTS(SELECT 1 FROM field_requests WHERE farm_id=? AND to_barn_id=?)
                    OR EXISTS(SELECT 1 FROM field_request_cattle WHERE farm_id=? AND from_barn_id=?)
                    OR EXISTS(SELECT 1 FROM farm_worker_barns WHERE farm_id=? AND barn_id=?)
                    OR EXISTS(SELECT 1 FROM production_batches WHERE farm_id=? AND barn_id=?)
                    OR EXISTS(SELECT 1 FROM lot_barns WHERE farm_id=? AND barn_id=?)
                """,Boolean.class,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id));
    }
    public void deleteBarn(UUID farm,UUID id) {
        jdbc.update("DELETE FROM barns WHERE farm_id=? AND id=?",farm,id);
    }
    public BatchResponse createBatch(UUID farm,CreateBatchRequest r) {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,expected_end_date,status,note,barn_id) VALUES (?,?,?,?,?,?,?,?)",
                id,farm,r.name().trim(),r.startDate(),r.expectedEndDate(),r.status().name(),r.note(),r.barnId());
        return batch(farm,id);
    }
    public BatchResponse updateBatch(UUID farm,UUID id,String name,LocalDate start,LocalDate end,BatchStatus status,String note,UUID barn) {
        jdbc.update("UPDATE production_batches SET name=?,start_date=?,expected_end_date=?,status=?,note=?,barn_id=?,updated_at=now() WHERE farm_id=? AND id=?",
                name,start,end,status.name(),note,barn,farm,id);
        return batch(farm,id);
    }
    /**
     * Whether any business history or active work ever pointed at the lot: cattle (any status, including sold/exited/deleted),
     * batch memberships, feeding schedules/logs/revisions/confirmations, expenses, sale plans, vaccine deferrals, lot documents,
     * FCR closes, or non-cancelled work tasks. Configuration links (lot_barns, care plan, keepers, troughs, appetite) cascade on delete.
     */
    public boolean batchInUse(UUID farm,UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM cattle WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM cattle_batch_memberships WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM daily_feed_logs WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM feeding_schedules WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM batch_feed_revisions WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM feed_completeness_confirmations WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM expense_records WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM sale_plans WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM vaccine_deferrals WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM lot_documents WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM fcr_period_closes WHERE farm_id=? AND production_batch_id=?)
                    OR EXISTS(SELECT 1 FROM work_task_specs s
                              JOIN work_tasks w ON w.farm_id=s.farm_id AND w.id=s.work_task_id
                              WHERE s.farm_id=? AND s.production_batch_id=? AND w.status<>'CANCELLED')
                """,Boolean.class,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id,farm,id));
    }
    /** Whether an open sale ticket (PLANNED or PARTIALLY_SOLD) still targets this lot. */
    public boolean hasOpenSalePlan(UUID farm,UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM sale_plans
                              WHERE farm_id=? AND production_batch_id=? AND status IN ('PLANNED','PARTIALLY_SOLD'))
                """,Boolean.class,farm,id));
    }
    public void deleteBatch(UUID farm,UUID id) {
        jdbc.update("DELETE FROM production_batches WHERE farm_id=? AND id=?",farm,id);
    }
    private static Instant instant(ResultSet row,String column) throws SQLException {
        Timestamp value=row.getTimestamp(column);
        return value==null?null:value.toInstant();
    }
    /** The running lot placed in a barn, if any. */
    public java.util.Optional<BatchResponse> runningLot(UUID farm,UUID barn) {
        return jdbc.query(LOT_SELECT+" JOIN lot_barns lb ON lb.farm_id=pb.farm_id AND lb.production_batch_id=pb.id"
                +" WHERE lb.farm_id=? AND lb.barn_id=? AND pb.status='ACTIVE'",batchMapper,farm,barn).stream().findFirst();
    }
    /** A running lot takes one more barn; the key on lot_barns refuses a barn another lot holds. */
    public void addLotBarn(UUID farm,UUID lot,UUID barn) {
        jdbc.update("INSERT INTO lot_barns(farm_id,barn_id,production_batch_id) VALUES (?,?,?)",farm,barn,lot);
    }
    /** A barn the lot no longer uses; when it was the lot's first barn, the oldest other one becomes the first. */
    public void removeLotBarn(UUID farm,UUID lot,UUID barn) {
        jdbc.update("DELETE FROM lot_barns WHERE farm_id=? AND production_batch_id=? AND barn_id=?",farm,lot,barn);
        jdbc.update("""
                UPDATE production_batches pb SET barn_id=(SELECT lb.barn_id FROM lot_barns lb WHERE lb.farm_id=pb.farm_id
                    AND lb.production_batch_id=pb.id ORDER BY lb.added_at,lb.barn_id LIMIT 1),updated_at=now()
                WHERE pb.farm_id=? AND pb.id=? AND pb.barn_id=?
                """,farm,lot,barn);
    }
    /** Active animals of the lot standing in this barn. */
    public long lotAnimalsIn(UUID farm,UUID lot,UUID barn) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM cattle WHERE farm_id=? AND production_batch_id=? AND barn_id=? AND status='ACTIVE' AND deleted_at IS NULL
                """,Long.class,farm,lot,barn);
    }
    public boolean hasOccupiedLotBarnElsewhere(UUID farm, UUID lot, UUID barn) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM cattle c
                    JOIN lot_barns lb ON lb.farm_id=c.farm_id AND lb.barn_id=c.barn_id AND lb.production_batch_id=c.production_batch_id
                    WHERE c.farm_id=? AND c.production_batch_id=? AND c.barn_id<>? AND c.status='ACTIVE' AND c.deleted_at IS NULL
                )
                """, Boolean.class, farm, lot, barn));
    }

    /** Active animals of a lot standing in another barn than this one, isolation aside. */
    public long animalsElsewhere(UUID farm,UUID lot,UUID barn) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM cattle c LEFT JOIN barns b ON b.farm_id=c.farm_id AND b.id=c.barn_id
                WHERE c.farm_id=? AND c.production_batch_id=? AND c.status='ACTIVE' AND c.deleted_at IS NULL
                  AND c.barn_id IS DISTINCT FROM ? AND b.purpose IS DISTINCT FROM 'ISOLATION'
                  AND NOT EXISTS(SELECT 1 FROM lot_barns lb WHERE lb.farm_id=c.farm_id AND lb.production_batch_id=c.production_batch_id
                                 AND lb.barn_id=c.barn_id)
                """,Long.class,farm,lot,barn);
    }
    public long activeBatchOccupancy(UUID farm,UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=? AND production_batch_id=? AND status='ACTIVE' AND deleted_at IS NULL",Long.class,farm,id);
    }

    public java.util.List<com.smartcattle.core_service.domain.catalog.api.CatalogLookup.NamedCandidate> matchingActiveBarns(UUID farm, String evidence) {
        if (farm == null || evidence == null || evidence.isBlank()) {
            return java.util.List.of();
        }
        return jdbc.query("""
                SELECT id, name FROM barns
                WHERE farm_id=? AND status='ACTIVE'
                  AND length(btrim(name)) >= 2
                  AND position(fold_vi(btrim(name)) in fold_vi(?)) > 0
                ORDER BY length(btrim(name)) DESC, id
                LIMIT 51
                """, (row, number) -> new com.smartcattle.core_service.domain.catalog.api.CatalogLookup.NamedCandidate(
                row.getObject("id", UUID.class), row.getString("name")), farm, evidence);
    }

    public java.util.List<com.smartcattle.core_service.domain.catalog.api.CatalogLookup.NamedCandidate> matchingActiveBatches(UUID farm, String evidence) {
        if (farm == null || evidence == null || evidence.isBlank()) {
            return java.util.List.of();
        }
        return jdbc.query("""
                SELECT id, name FROM production_batches
                WHERE farm_id=? AND status='ACTIVE'
                  AND length(btrim(name)) >= 2
                  AND position(fold_vi(btrim(name)) in fold_vi(?)) > 0
                ORDER BY length(btrim(name)) DESC, id
                LIMIT 51
                """, (row, number) -> new com.smartcattle.core_service.domain.catalog.api.CatalogLookup.NamedCandidate(
                row.getObject("id", UUID.class), row.getString("name")), farm, evidence);
    }
}
