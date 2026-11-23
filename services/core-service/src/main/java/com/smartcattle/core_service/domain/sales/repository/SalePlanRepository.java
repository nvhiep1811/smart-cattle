package com.smartcattle.core_service.domain.sales.repository;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import static com.smartcattle.core_service.domain.sales.dto.SalePlanDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Repository
@RequiredArgsConstructor
public class SalePlanRepository {
    private final JdbcTemplate jdbc;

    public Header get(UUID farm,UUID id) {
        return jdbc.query("select * from sale_plans where farm_id=? and id=?",this::header,farm,id)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    public PageResponse<Header> list(UUID farm,int page,int size) {
        PageResponse.validate(page,size);
        long total=jdbc.queryForObject("select count(*) from sale_plans where farm_id=?",Long.class,farm);
        var rows=jdbc.query("select * from sale_plans where farm_id=? order by created_at desc,id limit ? offset ?",
                this::header,farm,size,(long)page*size);
        return PageResponse.of(rows,page,size,total);
    }
    public List<Item> items(UUID farm,UUID plan) {
        return jdbc.query("""
                select i.*,c.code,c.status cattle_status,c.deleted_at from sale_plan_items i
                join cattle c on c.farm_id=i.farm_id and c.id=i.cattle_id
                where i.farm_id=? and i.sale_plan_id=? and i.preparation_status<>'REMOVED'
                order by i.position,i.id
                """,(r,n)->{
            var kg=r.getBigDecimal("expected_weight_kg");var price=r.getBigDecimal("expected_price_per_kg");
            return new Item(r.getObject("id",UUID.class),r.getObject("cattle_id",UUID.class),r.getString("code"),kg,price,
                    kg==null||price==null?null:kg.multiply(price).setScale(2,RoundingMode.HALF_UP),
                    r.getString("preparation_status"),r.getString("note"),r.getString("cattle_status"),
                    "ACTIVE".equals(r.getString("cattle_status"))&&r.getTimestamp("deleted_at")==null);
        },farm,plan);
    }
    /** Called under the shared farm command lock; cattle mutations use the same lock. */
    public void requireEligible(UUID farm,UUID cattle) {
        var states=jdbc.query("select status from cattle where farm_id=? and id=? and deleted_at is null for update",
                (r,n)->r.getString(1),farm,cattle);
        if(states.isEmpty())throw new OperationsNotFoundException();
        available("ACTIVE".equals(states.getFirst()),"Only active cattle can be selected for a sale plan");
    }
    public void create(UUID farm,UUID id,UUID actor,CreateRequest r,UUID lot) {
        jdbc.update("""
                insert into sale_plans(id,farm_id,name,expected_sale_date,selection_criteria,note,status,created_by,
                    production_batch_id,buyer,price_per_kg,pickup_at)
                values (?,?,?,?,?,?,'PLANNED',?,?,?,?,?)
                """,id,farm,r.name().trim(),r.expectedSaleDate(),trim(r.selectionCriteria()),trim(r.note()),actor,
                lot,trim(r.buyer()),r.pricePerKg(),r.pickupAt());
    }
    /** The lots the cows stand in (null for a cow in no lot), each once. */
    public List<UUID> lotsOf(UUID farm,List<UUID> cattle) {
        if(cattle.isEmpty())return List.of();
        String marks=String.join(",",java.util.Collections.nCopies(cattle.size(),"?"));
        var args=new java.util.ArrayList<Object>();args.add(farm);args.addAll(cattle);
        return jdbc.query("select distinct production_batch_id from cattle where farm_id=? and id in ("+marks+")",
                (r,n)->r.getObject(1,UUID.class),args.toArray());
    }
    /** Whether another open ticket (PLANNED / PARTIALLY_SOLD) is for this lot. */
    public boolean openTicketOf(UUID farm,UUID lot,UUID except) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from sale_plans where farm_id=? and production_batch_id=? and id<>?
                    and status in ('PLANNED','PARTIALLY_SOLD'))
                """,Boolean.class,farm,lot,except));
    }
    /** The cows' ear tags, in tag order. */
    public List<String> codesOf(UUID farm,List<UUID> cattle) {
        if(cattle.isEmpty())return List.of();
        return jdbc.queryForList("select code from cattle where farm_id=? and id = any(?) order by code",String.class,farm,cattle.toArray(UUID[]::new));
    }
    public void setLot(UUID farm,UUID plan,UUID lot) {
        jdbc.update("update sale_plans set production_batch_id=? where farm_id=? and id=?",lot,farm,plan);
    }
    /** Đóng phiếu: the cows not delivered leave it; with some delivered it is then COMPLETED. */
    public void close(UUID farm,UUID plan) {
        jdbc.update("update sale_plan_items set preparation_status='REMOVED',updated_at=now() where farm_id=? and sale_plan_id=? and preparation_status not in ('REMOVED','SOLD')",farm,plan);
        reconcileStatus(farm,plan);
        incrementVersion(farm,plan);
    }
    /** Soft removal retains item identity for future UC14 references and audit receipts. */
    public void replaceItems(UUID farm,UUID plan,List<ItemRequest> items) {
        long sold=jdbc.queryForObject("select count(*) from sale_plan_items where farm_id=? and sale_plan_id=? and preparation_status='SOLD'",Long.class,farm,plan);
        valid(sold+items.size()<=200,"At most 200 selected items including sold cattle");
        jdbc.update("update sale_plan_items set preparation_status='REMOVED',updated_at=now() where farm_id=? and sale_plan_id=? and preparation_status not in ('REMOVED','SOLD')",farm,plan);
        for(int position=0;position<items.size();position++) {
            var r=items.get(position);
            jdbc.update("""
                    insert into sale_plan_items(id,farm_id,sale_plan_id,cattle_id,position,expected_weight_kg,expected_price_per_kg,preparation_status,note)
                    values (?,?,?,?,?,?,?,?,?)
                    on conflict(sale_plan_id,cattle_id) do update set position=excluded.position,
                        expected_weight_kg=excluded.expected_weight_kg,expected_price_per_kg=excluded.expected_price_per_kg,
                        preparation_status=excluded.preparation_status,note=excluded.note,updated_at=now()
                    where sale_plan_items.preparation_status<>'SOLD'
                    """,UUID.randomUUID(),farm,plan,r.cattleId(),position,r.expectedWeightKg(),r.expectedPricePerKg(),r.preparationStatus().name(),trim(r.note()));
        }
        reconcileStatus(farm,plan);
    }
    public List<UUID> markCattleSold(UUID farm,UUID cattle) {
        return jdbc.query("""
                update sale_plan_items i set preparation_status='SOLD',updated_at=now()
                from sale_plans p where p.farm_id=i.farm_id and p.id=i.sale_plan_id
                  and p.status in ('PLANNED','PARTIALLY_SOLD') and i.farm_id=? and i.cattle_id=?
                  and i.preparation_status in ('PLANNED','READY') returning i.sale_plan_id
                """,(r,n)->r.getObject(1,UUID.class),farm,cattle);
    }
    public void reconcileStatus(UUID farm,UUID plan) {
        jdbc.update("""
                update sale_plans p set status=case
                  when not exists(select 1 from sale_plan_items i where i.farm_id=p.farm_id and i.sale_plan_id=p.id and i.preparation_status='SOLD') then 'PLANNED'
                  when exists(select 1 from sale_plan_items i where i.farm_id=p.farm_id and i.sale_plan_id=p.id and i.preparation_status in ('PLANNED','READY')) then 'PARTIALLY_SOLD'
                  else 'COMPLETED' end
                where p.farm_id=? and p.id=? and p.status<>'CANCELLED'
                """,farm,plan);
    }
    public void update(UUID farm,UUID id,UpdateRequest r) {
        jdbc.update("""
                update sale_plans set name=?,expected_sale_date=?,selection_criteria=?,note=?,
                    buyer=coalesce(?,buyer),price_per_kg=coalesce(?,price_per_kg),pickup_at=coalesce(?,pickup_at),
                    version=version+1,updated_at=now() where farm_id=? and id=?
                """,r.name().trim(),r.expectedSaleDate(),trim(r.selectionCriteria()),trim(r.note()),
                trim(r.buyer()),r.pricePerKg(),r.pickupAt(),farm,id);
    }
    public void incrementVersion(UUID farm,UUID id) {
        jdbc.update("update sale_plans set version=version+1,updated_at=now() where farm_id=? and id=?",farm,id);
    }
    public void cancel(UUID farm,UUID id,UUID actor,String reason) {
        jdbc.update("""
                update sale_plans set status='CANCELLED',cancel_reason=?,cancelled_by=?,cancelled_at=now(),
                    version=version+1,updated_at=now() where farm_id=? and id=?
                """,reason.trim(),actor,farm,id);
    }
    public void audit(UUID farm,UUID id,UUID actor,String action,String detail) {
        jdbc.update("insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail) values (?,?,?,?,'SALE_PLAN',?,?)",
                UUID.randomUUID(),farm,actor,action,id,detail);
    }
    private Header header(ResultSet r,int row) throws SQLException {
        return new Header(r.getObject("id",UUID.class),r.getObject("farm_id",UUID.class),r.getString("name"),
                r.getObject("expected_sale_date",LocalDate.class),r.getString("selection_criteria"),r.getString("note"),
                r.getString("status"),r.getLong("version"),r.getObject("created_by",UUID.class),
                instant(r,"created_at"),instant(r,"updated_at"),r.getString("cancel_reason"),r.getObject("cancelled_by",UUID.class),instant(r,"cancelled_at"),
                r.getObject("production_batch_id",UUID.class),r.getString("buyer"),r.getBigDecimal("price_per_kg"),
                r.getObject("pickup_at",java.time.LocalDateTime.class));
    }
    private static Instant instant(ResultSet r,String column) throws SQLException {
        var value=r.getTimestamp(column);return value==null?null:value.toInstant();
    }
    private static String trim(String value) {return value==null?null:value.trim();}
}
