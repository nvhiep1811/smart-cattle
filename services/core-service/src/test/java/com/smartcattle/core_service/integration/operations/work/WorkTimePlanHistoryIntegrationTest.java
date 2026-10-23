package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class WorkTimePlanHistoryIntegrationTest extends WorkTaskTestSupport {
    @Autowired WorkTimeService times;
    @Autowired FeedService feeds;
    @Autowired JsonMapper json;
    private void changeDurationFromFebruary(Fixture f) {
        UUID barn=UUID.randomUUID(),type=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Fixture',100,'ACTIVE')",barn,f.farm());
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Hay','kg',1,'ACTIVE')",type,f.farm());
        var request=json.convertValue(Map.of("barnId",barn,"feedTypeId",type,"plannedQuantity",1,"scheduledTime","10:00",
                "startDate","2090-01-01","frequency","DAILY","assignedMembershipId",f.workerMember(),"durationMinutes",60),ScheduleRequest.class);
        var source=as(f.owner(),()->feeds.createSchedule(f.farm(),UUID.randomUUID().toString(),request));
        as(f.owner(),()->times.repairTiming(f.farm(),new SourceRef(SourceType.FEEDING,source.id()),UUID.randomUUID().toString(),new TimingRequest(1L,30,null,null,LocalDate.parse("2090-02-01"))));
    }
    private Plan proposed(Fixture f,String date) {
        var window=new Window(LocalDateTime.parse(date+"T10:45"),LocalDateTime.parse(date+"T11:00"));
        return new Plan(UUID.randomUUID(),f.farm(),new SourceRef(SourceType.STANDALONE,UUID.randomUUID()),f.workerMember(),null,window.startsAt().toLocalDate(),0,null,window);
    }
    @Test void futureEffectiveRepairRetainsPreviouslyApprovedJanuaryCoverage() {
        var f=fixture();changeDurationFromFebruary(f);
        assertThatThrownBy(()->times.assertAssignmentAvailable(proposed(f,"2090-01-15")))
                .isInstanceOfSatisfying(WorkTimeConflictException.class,e->assertThat(e.detail().reason()).isEqualTo(WorkTimeConflictException.Reason.OVERLAP));
    }
    @Test void futureEffectiveRepairDoesNotApplyOldDurationToFebruary() {
        var f=fixture();changeDurationFromFebruary(f);
        assertThatCode(()->times.assertAssignmentAvailable(proposed(f,"2090-02-15"))).doesNotThrowAnyException();
    }
}
