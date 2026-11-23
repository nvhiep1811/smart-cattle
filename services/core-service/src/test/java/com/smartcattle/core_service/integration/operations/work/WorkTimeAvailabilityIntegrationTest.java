package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.common.exception.AppException;
import java.lang.reflect.InvocationTargetException;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class WorkTimeAvailabilityIntegrationTest extends WorkTaskTestSupport {
    @Autowired ApplicationContext context;
    @Autowired JsonMapper json;
    @Autowired WorkTaskRequestDecoder decoder;

    private JsonNode availability(Fixture f,UUID actor,LocalDateTime starts,LocalDateTime ends,LocalDateTime until) {
        try {
            Class<?> serviceType=Class.forName("com.smartcattle.core_service.domain.operations.work.WorkTimeAvailabilityService");
            Class<?> queryType=Class.forName("com.smartcattle.core_service.domain.operations.work.WorkTimeDtos$AvailabilityQuery");
            Object query=json.convertValue(Map.of("startsAt",starts.toString(),"endsAt",ends.toString(),"searchUntil",until.toString(),"membershipId",f.workerMember(),"page",0,"size",20),queryType);
            return as(actor,()->{
                try {return json.valueToTree(serviceType.getMethod("availability",UUID.class,queryType).invoke(context.getBean(serviceType),f.farm(),query));}
                catch(InvocationTargetException e) {if(e.getCause() instanceof RuntimeException cause)throw cause;throw new AssertionError(e.getCause());}
                catch(ReflectiveOperationException e) {throw new AssertionError("Approved availability API is missing",e);}
            });
        } catch(ClassNotFoundException e) {throw new AssertionError("Approved availability API is missing",e);}
    }
    private void task(Fixture f,LocalDateTime at,LocalDateTime end) {
        as(f.owner(),()->lifecycle.create(f.farm(),UUID.randomUUID().toString(),decoder.create(json.valueToTree(Map.of("title","Fixture","scheduledAt",at.toString(),"busyUntil",end.toString(),"dueAt",end.plusHours(1).toString(),"priority","NORMAL","assignedMembershipId",f.workerMember())))));
    }
    @Test void previousDaySlotBlocksMorningAvailability() {
        var f=fixture();var at=LocalDateTime.of(2090,1,1,23,30);task(f,at,at.plusHours(2));
        var item=availability(f,f.owner(),at.plusMinutes(60),at.plusMinutes(90),at.plusHours(4)).path("items").get(0);
        assertThat(item.path("state").asString()).isEqualTo("CONFLICT");
        assertThat(item.path("nextFreeStart").asString()).isEqualTo("2090-01-02T01:30:00");
    }
    @Test void suggestedStartContainsFullDuration() {
        var f=fixture();var at=LocalDateTime.of(2090,1,2,8,0);task(f,at,at.plusHours(1));task(f,at.plusMinutes(90),at.plusMinutes(150));
        var item=availability(f,f.owner(),at,at.plusHours(1),at.plusHours(4)).path("items").get(0);
        assertThat(item.path("nextFreeStart").asString()).isEqualTo("2090-01-02T10:30:00");
    }
    @Test void busyBeyondResponseCapStillBlocks() {
        var f=fixture();var at=LocalDateTime.of(2090,1,2,8,0);
        for(int i=0;i<60;i++)task(f,at.plusMinutes(i),at.plusMinutes(i+1));
        var item=availability(f,f.owner(),at,at.plusMinutes(1),at.plusHours(2)).path("items").get(0);
        assertThat(item.path("state").asString()).isEqualTo("CONFLICT");
        assertThat(item.path("busy").size()).isEqualTo(50);
        assertThat(item.path("busyTotal").asInt()).isEqualTo(60);
        assertThat(item.path("busyTruncated").asBoolean()).isTrue();
        assertThat(item.path("nextFreeStart").asString()).isEqualTo("2090-01-02T09:00:00");
    }
    @Test void unknownDoesNotSuggestFalseFreeStart() {
        var f=fixture();var at=LocalDateTime.of(2090,1,2,8,0);
        jdbc.update("insert into work_tasks(id,farm_id,title,priority,status,scheduled_at,due_at,assigned_membership_id,created_by) values (?,?,'Legacy','NORMAL','PLANNED',?,?,?,?)",UUID.randomUUID(),f.farm(),at,at.plusHours(1),f.workerMember(),f.owner());
        var item=availability(f,f.owner(),at,at.plusHours(1),at.plusHours(4)).path("items").get(0);
        assertThat(item.path("state").asString()).isEqualTo("UNVERIFIED");
        assertThat(item.path("availabilityVerified").asBoolean()).isFalse();
        assertThat(item.path("nextFreeStart").isNull()).isTrue();
    }
    @Test void workerAndOtherFarmCannotReadTeamAvailability() {
        var f=fixture();var other=fixture();var at=LocalDateTime.of(2090,1,2,8,0);
        assertThatThrownBy(()->availability(f,f.worker(),at,at.plusHours(1),at.plusHours(4))).isInstanceOf(AppException.class);
        assertThatThrownBy(()->availability(f,other.owner(),at,at.plusHours(1),at.plusHours(4))).isInstanceOf(AppException.class);
    }
}
