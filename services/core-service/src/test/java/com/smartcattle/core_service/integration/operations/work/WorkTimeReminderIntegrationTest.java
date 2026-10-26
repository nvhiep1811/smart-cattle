package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.notifications.repository.WorkReminderRepository;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class WorkTimeReminderIntegrationTest extends WorkTaskTestSupport {
    @Autowired WorkReminderRepository reminders;
    @Autowired WorkService work;
    @Autowired WorkTimeService times;
    private UUID legacyVaccine(Fixture f) {
        UUID id=UUID.randomUUID();
        jdbc.update("insert into vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,assigned_membership_id,status,created_by) values (?,?,'FARM','Fixture','Fixture','Fixture','2090-01-01',?,'PLANNED',?)",id,f.farm(),f.workerMember(),f.owner());
        work.vaccinationProgress(f.farm(),id,LocalDate.of(2090,1,1).atStartOfDay(),f.workerMember(),f.owner(),"PLANNED");
        return id;
    }
    @Test void repairedDateOnlyIdentityRemindsAtApprovedClockNotMidnight() {
        var f=fixture();var id=legacyVaccine(f);
        as(f.owner(),()->times.repairTiming(f.farm(),new SourceRef(SourceType.VACCINATION,id),"repair",new TimingRequest(0L,30,null,LocalTime.of(10,0),null)));
        assertThat(reminders.insertDue(f.farm(),LocalDate.of(2090,1,1).atTime(9,45),LocalDate.of(2090,1,1).atTime(10,15))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select content from notifications where farm_id=? and type='SCHEDULE'",String.class,f.farm())).contains("10:00").doesNotContain("00:00");
    }
    @Test void legacyDateOnlyReminderStatesUnknownTimeAndIsDeduplicatedAllDay() {
        var f=fixture();legacyVaccine(f);
        assertThat(reminders.insertDue(f.farm(),LocalDate.of(2090,1,1).atTime(9,45),LocalDate.of(2090,1,1).atTime(10,15))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select content from notifications where farm_id=? and type='SCHEDULE'",String.class,f.farm())).contains("01/01/2090").contains("chưa xác định giờ").doesNotContain("00:00");
        assertThat(reminders.insertDue(f.farm(),LocalDate.of(2090,1,1).atTime(12,0),LocalDate.of(2090,1,1).atTime(12,30))).isZero();
    }
}
