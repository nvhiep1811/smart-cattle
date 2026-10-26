package com.smartcattle.core_service.domain.operations.feed;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.*;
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
}
