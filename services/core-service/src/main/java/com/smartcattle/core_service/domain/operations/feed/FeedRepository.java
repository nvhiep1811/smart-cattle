package com.smartcattle.core_service.domain.operations.feed;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.*;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.time.temporal.ChronoUnit;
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
                    predecessor_id,replacement_reason)
                SELECT ?,old.farm_id,old.barn_id,old.production_batch_id,old.feed_type_id,old.schedule_id,
                    old.occurrence_at,?,?,old.unit,old.unit_price,
                    old.quantity_kg * ?::numeric / old.quantity,?::numeric * old.unit_price,old.note,'ACTIVE',?,old.id,?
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
}
