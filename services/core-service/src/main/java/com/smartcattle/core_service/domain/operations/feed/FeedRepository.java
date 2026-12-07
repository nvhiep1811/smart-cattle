package com.smartcattle.core_service.domain.operations.feed;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.*;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
@Repository @RequiredArgsConstructor
public class FeedRepository {
    private final JdbcTemplate jdbc;
    public boolean typeReferenced(UUID farm,UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from feeding_schedules where farm_id=? and feed_type_id=?)
                    or exists(select 1 from daily_feed_logs where farm_id=? and feed_type_id=?)
                """,Boolean.class,farm,id,farm,id));
    }
    public ScheduleStatus resultStatus(UUID farm,FeedSchedule schedule) {
        long count=jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=? and schedule_id=? and status='ACTIVE'",Long.class,farm,schedule.id());
        if(count==0)return ScheduleStatus.PLANNED;
        if(schedule.endDate()!=null&&count==ChronoUnit.DAYS.between(schedule.startDate(),schedule.endDate())+1)return ScheduleStatus.COMPLETED;
        return ScheduleStatus.IN_PROGRESS;
    }

    /** Caller owns the farm lock and transaction. Copy identity and valuation from the immutable predecessor,
     * not the current catalog, source schedule clock or employee assignment. Never touch work tasks. */
    public void insertReplacement(UUID farm,UUID predecessor,UUID id,UUID actor,ReplaceRequest request) {
        int inserted=jdbc.update("""
                INSERT INTO daily_feed_logs(id,farm_id,barn_id,production_batch_id,feed_type_id,schedule_id,
                    occurrence_at,fed_at,quantity,unit,unit_price,quantity_kg,cost_amount,note,status,created_by,
                    work_task_id,fed_by,predecessor_id,replacement_reason)
                SELECT ?,old.farm_id,old.barn_id,old.production_batch_id,old.feed_type_id,old.schedule_id,
                    old.occurrence_at,?,?,old.unit,old.unit_price,
                    old.quantity_kg * ?::numeric / old.quantity,?::numeric * old.unit_price,old.note,'ACTIVE',?,
                    old.work_task_id,old.fed_by,old.id,?
                FROM daily_feed_logs old
                JOIN feeding_schedules s ON s.farm_id=old.farm_id AND s.id=old.schedule_id
                WHERE old.farm_id=? AND old.id=? AND old.status='VOIDED' AND s.status='CANCELLED'
                    AND s.cancellation_effective_at IS NOT NULL AND old.occurrence_at<s.cancellation_effective_at
                    AND NOT EXISTS(SELECT 1 FROM daily_feed_logs successor
                        WHERE successor.farm_id=old.farm_id AND successor.predecessor_id=old.id)
                    AND NOT EXISTS(SELECT 1 FROM daily_feed_logs active
                        WHERE active.farm_id=old.farm_id AND active.schedule_id=old.schedule_id
                            AND active.occurrence_at=old.occurrence_at AND active.status='ACTIVE')
                """,id,request.fedAt(),request.actualQuantity(),request.actualQuantity(),request.actualQuantity(),
                actor,request.reason().strip(),farm,predecessor);
        if(inserted!=1)throw new AppException(ErrorCode.CONFLICT,
                "Replacement requires an unreplaced voided occurrence strictly before a cancelled schedule's known cutoff");
    }

    public record RepriceCandidate(UUID id,UUID productionBatchId,LocalDateTime fedAt,BigDecimal quantity,
                                   BigDecimal unitPrice,BigDecimal costAmount) {}

    public List<RepriceCandidate> activeLogsForReprice(UUID farm,UUID feedTypeId,LocalDateTime from,LocalDateTime to,UUID batchId) {
        if(batchId!=null) {
            return jdbc.query("""
                    SELECT id,production_batch_id,fed_at,quantity,unit_price,cost_amount
                    FROM daily_feed_logs
                    WHERE farm_id=? AND feed_type_id=? AND production_batch_id=? AND status='ACTIVE'
                      AND fed_at>=? AND fed_at<?
                    ORDER BY fed_at,id
                    """,(r,n)->new RepriceCandidate(r.getObject("id",UUID.class),r.getObject("production_batch_id",UUID.class),
                    r.getTimestamp("fed_at").toLocalDateTime(),r.getBigDecimal("quantity"),r.getBigDecimal("unit_price"),
                    r.getBigDecimal("cost_amount")),farm,feedTypeId,batchId,Timestamp.valueOf(from),Timestamp.valueOf(to));
        }
        return jdbc.query("""
                SELECT id,production_batch_id,fed_at,quantity,unit_price,cost_amount
                FROM daily_feed_logs
                WHERE farm_id=? AND feed_type_id=? AND status='ACTIVE'
                  AND fed_at>=? AND fed_at<?
                ORDER BY fed_at,id
                """,(r,n)->new RepriceCandidate(r.getObject("id",UUID.class),r.getObject("production_batch_id",UUID.class),
                r.getTimestamp("fed_at").toLocalDateTime(),r.getBigDecimal("quantity"),r.getBigDecimal("unit_price"),
                r.getBigDecimal("cost_amount")),farm,feedTypeId,Timestamp.valueOf(from),Timestamp.valueOf(to));
    }

    /** Inserts an audited replacement feed log preserving provenance and quantity, updating only unit_price and cost_amount. */
    public void insertPriceReplacement(UUID farm,UUID predecessor,UUID id,UUID actor,BigDecimal newUnitPrice,String reason) {
        int inserted=jdbc.update("""
                INSERT INTO daily_feed_logs(id,farm_id,barn_id,production_batch_id,feed_type_id,schedule_id,
                    occurrence_at,fed_at,quantity,unit,unit_price,quantity_kg,cost_amount,note,status,created_by,
                    work_task_id,fed_by,predecessor_id,replacement_reason)
                SELECT ?,old.farm_id,old.barn_id,old.production_batch_id,old.feed_type_id,old.schedule_id,
                    old.occurrence_at,old.fed_at,old.quantity,old.unit,?,old.quantity_kg,
                    round(old.quantity * ?::numeric, 2),old.note,'ACTIVE',?,
                    old.work_task_id,old.fed_by,old.id,?
                FROM daily_feed_logs old
                WHERE old.farm_id=? AND old.id=? AND old.status='VOIDED'
                  AND NOT EXISTS(SELECT 1 FROM daily_feed_logs s WHERE s.farm_id=old.farm_id AND s.predecessor_id=old.id)
                """,id,newUnitPrice,newUnitPrice,actor,reason,farm,predecessor);
        if(inserted!=1)throw new AppException(ErrorCode.CONFLICT,"Could not insert price replacement for feed log "+predecessor);
    }
}
