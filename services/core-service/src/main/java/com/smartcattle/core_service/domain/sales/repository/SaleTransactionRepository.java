package com.smartcattle.core_service.domain.sales.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;
import static com.smartcattle.core_service.domain.sales.dto.SaleTransactionDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Repository @RequiredArgsConstructor
public class SaleTransactionRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public record StoredPreview(Preview preview,boolean expired,UUID saleId) {}
    public void storePreview(UUID farm,UUID actor,Preview p) {
        try {
            jdbc.update("insert into sale_previews(id,farm_id,created_by,payload,expires_at) values (?,?,?,?::jsonb,?)",
                    p.id(),farm,actor,json.writeValueAsString(p),Timestamp.from(p.expiresAt()));
        } catch(JsonProcessingException e) {throw new IllegalStateException("Cannot encode sale preview",e);}
    }
    public StoredPreview preview(UUID farm,UUID actor,UUID id) {
        return jdbc.query("select payload::text,expires_at<=clock_timestamp() expired,sale_transaction_id from sale_previews where farm_id=? and created_by=? and id=? for update",
                (r,n)->{
                    try {
                        String payload=r.getString(1);
                        Preview value=payload==null?null:json.readValue(payload,Preview.class);
                        return new StoredPreview(value,r.getBoolean(2),r.getObject(3,UUID.class));
                    }
                    catch(JsonProcessingException e) {throw new IllegalStateException("Cannot decode sale preview",e);}
                },farm,actor,id).stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    public record LinkedPlanItem(UUID cattleId,long version,String status,String preparationStatus) {}
    public Map<UUID,LinkedPlanItem> linkedPlanItems(UUID farm,Collection<UUID> items) {
        var ids=items.stream().filter(Objects::nonNull).distinct().toList();
        if(ids.isEmpty())return Map.of();
        var result=new HashMap<UUID,LinkedPlanItem>();
        new NamedParameterJdbcTemplate(jdbc).query("""
                select i.id,i.cattle_id,p.version,p.status,i.preparation_status from sale_plan_items i
                join sale_plans p on p.farm_id=i.farm_id and p.id=i.sale_plan_id
                where i.farm_id=:farm and i.id in (:ids)
                """,Map.of("farm",farm,"ids",ids),(r,n)->{
            return Map.entry(r.getObject(1,UUID.class),new LinkedPlanItem(r.getObject(2,UUID.class),r.getLong(3),r.getString(4),r.getString(5)));
        }).forEach(row->result.put(row.getKey(),row.getValue()));
        return Map.copyOf(result);
    }
    public void insert(UUID farm,UUID actor,UUID sale,Preview p) {insert(farm,actor,sale,p,java.util.Map.of());}
    /** A sale whose cows may each have their own time (a delivery: the time each boarded); lines are immutable after. */
    public void insert(UUID farm,UUID actor,UUID sale,Preview p,java.util.Map<UUID,java.time.LocalDateTime> soldAt) {
        jdbc.update("""
                insert into sale_transactions(id,farm_id,sold_at,buyer_info,document_code,note,cattle_count,total_weight_kg,total_amount,confirmed_by)
                values (?,?,?,?,?,?,?,?,?,?)
                """,sale,farm,p.soldAt(),p.buyerInfo(),p.documentCode(),p.note(),p.cattleCount(),p.totalWeightKg(),p.totalAmount(),actor);
        int position=0;
        for(var line:p.items()) {
            jdbc.update("""
                    insert into cattle_sale_items(id,farm_id,sale_transaction_id,cattle_id,cattle_code,position,actual_weight_kg,price_per_kg,sale_plan_item_id,plan_version,note,sold_at)
                    values (?,?,?,?,?,?,?,?,?,?,?,?)
                    """,UUID.randomUUID(),farm,sale,line.cattleId(),line.cattleCode(),position++,line.actualWeightKg(),line.pricePerKg(),line.salePlanItemId(),line.planVersion(),line.note(),
                    soldAt.get(line.cattleId()));
        }
    }
    public void markSold(UUID farm,UUID cattle,UUID actor) {
        int changed=jdbc.update("update cattle set status='SOLD',updated_at=now() where farm_id=? and id=? and status='ACTIVE' and deleted_at is null",farm,cattle);
        available(changed==1,"Cattle changed during confirmation");
        jdbc.update("insert into cattle_audit_logs(id,farm_id,cattle_id,actor_id,action) values (?,?,?,?,'SOLD')",UUID.randomUUID(),farm,cattle,actor);
    }
    public void finish(UUID farm,UUID actor,UUID preview,UUID sale) {
        jdbc.update("update sale_previews set sale_transaction_id=?,payload=null,tombstone_expires_at=null where farm_id=? and id=?",
                sale,farm,preview);
        jdbc.update("update cattle_command_receipts set response=null,response_redacted_at=CURRENT_TIMESTAMP where farm_id=? and user_id=? and method='POST' "
                + "and route='/sale-transactions/preview' and response->>'id'=?",farm,actor,preview.toString());
        jdbc.update("insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id) values (?,?,?,'CONFIRM','SALE',?)",UUID.randomUUID(),farm,actor,sale);
    }
    public void suppressConfirmationResponse(UUID farm,UUID actor,String commandKey) {
        jdbc.update("update cattle_command_receipts set response=null where farm_id=? and user_id=? and method='POST' "
                + "and route='/sale-transactions/confirm' and command_key=?",farm,actor,commandKey);
    }
    public Sale get(UUID farm,UUID id) {
        var header=jdbc.query("select * from sale_transactions where farm_id=? and id=?",this::header,farm,id)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
        var lines=jdbc.query("select * from cattle_sale_items where farm_id=? and sale_transaction_id=? order by position,id",(r,n)->new Line(
                r.getObject("cattle_id",UUID.class),r.getString("cattle_code"),r.getBigDecimal("actual_weight_kg"),r.getBigDecimal("price_per_kg"),
                r.getBigDecimal("amount"),r.getObject("sale_plan_item_id",UUID.class),r.getObject("plan_version",Long.class),r.getString("note")),farm,id);
        return new Sale(header.id(),header.farmId(),header.soldAt(),header.buyerInfo(),header.documentCode(),header.note(),header.cattleCount(),
                header.totalWeightKg(),header.totalAmount(),header.confirmedBy(),header.createdAt(),List.copyOf(lines));
    }
    public PageResponse<Sale> list(UUID farm,int page,int size) {
        PageResponse.validate(page,size);
        long count=jdbc.queryForObject("select count(*) from sale_transactions where farm_id=?",Long.class,farm);
        return PageResponse.of(jdbc.query("select * from sale_transactions where farm_id=? order by created_at desc,id limit ? offset ?",
                this::header,farm,size,(long)page*size),page,size,count);
    }
    private Sale header(ResultSet r,int row) throws SQLException {
        return new Sale(r.getObject("id",UUID.class),r.getObject("farm_id",UUID.class),r.getObject("sold_at",LocalDateTime.class),r.getString("buyer_info"),
                r.getString("document_code"),r.getString("note"),r.getInt("cattle_count"),r.getBigDecimal("total_weight_kg"),r.getBigDecimal("total_amount"),
                r.getObject("confirmed_by",UUID.class),r.getTimestamp("created_at").toInstant(),null);
    }
}
