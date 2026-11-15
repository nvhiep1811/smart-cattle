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
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class CatalogRepository {
    private final JdbcTemplate jdbc;
    private static final String BARNS = """
            SELECT b.*,(SELECT count(*) FROM cattle c WHERE c.farm_id=b.farm_id AND c.barn_id=b.id AND c.status='ACTIVE' AND c.deleted_at IS NULL) occupancy FROM barns b
            """;
    private final RowMapper<BarnResponse> barnMapper=(r,n)->new BarnResponse(r.getObject("id",UUID.class),r.getObject("farm_id",UUID.class),
            r.getString("name"),r.getInt("capacity"),BarnStatus.valueOf(r.getString("status")),r.getString("description"),
            r.getLong("occupancy"),instant(r,"created_at"),instant(r,"updated_at"),layout(r));
    /** Reads the V118 setup columns of a barns row. */
    public static BarnLayout layout(ResultSet r) throws SQLException {
        String purpose=r.getString("purpose");
        return new BarnLayout(purpose==null?null:BarnPurpose.valueOf(purpose),BarnLayoutType.valueOf(r.getString("layout_type")),
                r.getBigDecimal("length_m"),r.getBigDecimal("width_m"),
                r.getObject("row_count",Integer.class),r.getObject("slots_per_row",Integer.class));
    }
    private final RowMapper<BatchResponse> batchMapper=(r,n)->new BatchResponse(r.getObject("id",UUID.class),r.getObject("farm_id",UUID.class),
            r.getString("name"),r.getObject("start_date",LocalDate.class),r.getObject("expected_end_date",LocalDate.class),
            BatchStatus.valueOf(r.getString("status")),r.getString("note"),instant(r,"created_at"),instant(r,"updated_at"));
    public BarnResponse barn(UUID farm,UUID id) {
        return jdbc.query(BARNS+" WHERE b.farm_id=? AND b.id=?",barnMapper,farm,id).stream().findFirst()
                .orElseThrow(()->new AppException(ErrorCode.RESOURCE_NOT_FOUND,"Resource not found in selected farm"));
    }
    public BatchResponse batch(UUID farm,UUID id) {
        return jdbc.query("SELECT * FROM production_batches WHERE farm_id=? AND id=?",batchMapper,farm,id).stream().findFirst()
                .orElseThrow(()->new AppException(ErrorCode.RESOURCE_NOT_FOUND,"Resource not found in selected farm"));
    }
    public PageResponse<BarnResponse> barns(UUID farm,int page,int size) {
        return PageResponse.of(jdbc.query(BARNS+" WHERE b.farm_id=? ORDER BY b.created_at,b.id LIMIT ? OFFSET ?",barnMapper,farm,size,(long)page*size),
                page,size,jdbc.queryForObject("SELECT count(*) FROM barns WHERE farm_id=?",Long.class,farm));
    }
    public PageResponse<BatchResponse> batches(UUID farm,int page,int size) {
        return PageResponse.of(jdbc.query("SELECT * FROM production_batches WHERE farm_id=? ORDER BY created_at,id LIMIT ? OFFSET ?",batchMapper,farm,size,(long)page*size),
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
    public BatchResponse createBatch(UUID farm,CreateBatchRequest r) {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,expected_end_date,status,note) VALUES (?,?,?,?,?,?,?)",
                id,farm,r.name().trim(),r.startDate(),r.expectedEndDate(),r.status().name(),r.note());
        return batch(farm,id);
    }
    public BatchResponse updateBatch(UUID farm,UUID id,String name,LocalDate start,LocalDate end,BatchStatus status,String note) {
        jdbc.update("UPDATE production_batches SET name=?,start_date=?,expected_end_date=?,status=?,note=?,updated_at=now() WHERE farm_id=? AND id=?",
                name,start,end,status.name(),note,farm,id);
        return batch(farm,id);
    }
    private static Instant instant(ResultSet row,String column) throws SQLException {
        Timestamp value=row.getTimestamp(column);
        return value==null?null:value.toInstant();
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
                  AND position(lower(btrim(name)) in lower(?)) > 0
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
                  AND position(lower(btrim(name)) in lower(?)) > 0
                ORDER BY length(btrim(name)) DESC, id
                LIMIT 51
                """, (row, number) -> new com.smartcattle.core_service.domain.catalog.api.CatalogLookup.NamedCandidate(
                row.getObject("id", UUID.class), row.getString("name")), farm, evidence);
    }
}
