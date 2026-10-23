package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.lang.reflect.InvocationTargetException;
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
class WorkTimeRepairIntegrationTest extends WorkTaskTestSupport {
    @Autowired WorkTimeService times;
    @Autowired JsonMapper json;
    private UUID legacy(Fixture f,String state) {
        UUID id=UUID.randomUUID();
        jdbc.update("insert into work_tasks(id,farm_id,title,priority,scheduled_at,due_at,assigned_membership_id,created_by,status,progress_percent) values (?,?,'Legacy','NORMAL','2026-01-01 08:00','2026-01-01 10:00',?,?,?,?)",id,f.farm(),f.workerMember(),f.owner(),state,state.equals("COMPLETED")?100:0);
        return id;
    }
    private Plan repair(Fixture f,UUID task,String key,Map<String,Object> input) {
        try {
            Class<?> request=Class.forName("com.smartcattle.core_service.domain.operations.work.WorkTimeDtos$TimingRequest");
            return as(f.owner(),()->{
                try {return (Plan)times.getClass().getMethod("repairTiming",UUID.class,SourceRef.class,String.class,request)
                        .invoke(times,f.farm(),new SourceRef(SourceType.STANDALONE,task),key,json.convertValue(input,request));}
                catch(InvocationTargetException e) {if(e.getCause() instanceof RuntimeException r)throw r;throw new AssertionError(e.getCause());}
                catch(ReflectiveOperationException e) {throw new AssertionError("Approved repair command is missing",e);}
            });
        } catch(ClassNotFoundException e) {throw new AssertionError("Approved timing request is missing",e);}
    }
    @Test void legacyRepairDoesNotRewriteBusinessIdentityOrAuditTime() {
        var f=fixture();UUID task=legacy(f,"PLANNED");String before=jdbc.queryForObject("select created_at::text from work_tasks where id=?",String.class,task);
        assertThatCode(()->repair(f,task,UUID.randomUUID().toString(),Map.of("expectedVersion",0,"busyUntil","2026-01-01T09:00"))).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select scheduled_at::text from work_tasks where id=?",String.class,task)).isEqualTo("2026-01-01 08:00:00");
        assertThat(jdbc.queryForObject("select created_at::text from work_tasks where id=?",String.class,task)).isEqualTo(before);
        assertThat(jdbc.queryForObject("select timing_state from work_tasks where id=?",String.class,task)).isEqualTo("RESERVED");
    }
    @Test void completedLegacyHistoryCannotAcquireNewReservation() {
        var f=fixture();UUID task=legacy(f,"COMPLETED");
        assertThatThrownBy(()->repair(f,task,UUID.randomUUID().toString(),Map.of("expectedVersion",0,"busyUntil","2026-01-01T09:00")))
                .isInstanceOfSatisfying(AppException.class,e->assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(jdbc.queryForObject("select count(*) from work_time_slots where farm_id=?",Integer.class,f.farm())).isZero();
    }
    @Test void repairReplayIsExactAndDoesNotIncrementPlanVersion() {
        var f=fixture();UUID task=legacy(f,"PLANNED");String key=UUID.randomUUID().toString();var input=Map.<String,Object>of("expectedVersion",0,"busyUntil","2026-01-01T09:00");
        assertThatCode(()->repair(f,task,key,input)).doesNotThrowAnyException();
        var first=repair(f,task,key,input);assertThat(repair(f,task,key,input)).isEqualTo(first);
        assertThat(first.version()).isEqualTo(1);
    }
}
