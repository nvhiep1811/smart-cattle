package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SplitRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Placement;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.common.exception.AppException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class WorkTimeRoundTerminalIdentityIntegrationTest extends WorkTaskTestSupport {
    @Autowired FeedService feeds;
    @Autowired WorkTimeService times;
    private FeedDtos.FeedSchedule source(Fixture f) {
        UUID barn=UUID.randomUUID(),type=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,10,'ACTIVE')",barn,f.farm(),"Terminal "+barn);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,?,'kg',1,'ACTIVE')",type,f.farm(),"Terminal "+type);
        return as(f.owner(),()->feeds.createSchedule(f.farm(),UUID.randomUUID().toString(),new FeedDtos.ScheduleRequest(barn,null,type,BigDecimal.ONE,LocalTime.of(10,0),LocalDate.of(2090,1,1),null,FeedDtos.Frequency.DAILY,null,60)));
    }
    @Test void splitCannotSilentlyReuseCancelledHistoricalOccurrenceIdentity() {
        var f=fixture();var a=source(f);var b=source(f);var day=LocalDate.of(2090,1,1);
        var round=as(f.owner(),()->times.createRound(f.farm(),"group",new RoundRequest(List.of(a.id(),b.id()),Map.of(a.id(),1L,b.id(),1L),day,f.workerMember())));
        jdbc.update("insert into work_tasks(id,farm_id,feeding_schedule_id,scheduled_at,assigned_membership_id,status,created_by) values (?,?,?,?,?,'CANCELLED',?)",UUID.randomUUID(),f.farm(),a.id(),day.atTime(11,0),f.workerMember(),f.owner());
        assertThatThrownBy(()->as(f.owner(),()->times.splitRound(f.farm(),round.round().id(),"split",new SplitRequest(1L,day,List.of(new Placement(a.id(),2L,f.workerMember(),LocalTime.of(11,0),60),new Placement(b.id(),2L,f.workerMember(),LocalTime.of(12,0),60))))))
                .isInstanceOf(AppException.class).hasMessageContaining("historical");
    }
}
