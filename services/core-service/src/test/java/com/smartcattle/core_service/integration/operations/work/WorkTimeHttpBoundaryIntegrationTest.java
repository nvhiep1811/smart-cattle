package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WorkTimeHttpBoundaryIntegrationTest extends WorkTaskTestSupport {
    @Autowired MockMvc mvc;
    @Autowired FeedService feeds;
    @Autowired WorkTimeService times;
    private User principal(UUID id) {return User.builder().id(id).enabled(true).build();}
    private RequestPostProcessor user(User principal) {return authentication(new UsernamePasswordAuthenticationToken(principal,null,List.of()));}
    private FeedDtos.FeedSchedule source(Fixture f) {
        UUID barn=UUID.randomUUID(),type=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,10,'ACTIVE')",barn,f.farm(),"HTTP "+barn);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,?,'kg',1,'ACTIVE')",type,f.farm(),"HTTP "+type);
        return as(f.owner(),()->feeds.createSchedule(f.farm(),UUID.randomUUID().toString(),new FeedDtos.ScheduleRequest(barn,null,type,BigDecimal.ONE,LocalTime.of(10,0),LocalDate.of(2090,1,1),null,FeedDtos.Frequency.DAILY,null,60)));
    }
    @Test void roundReadIsOwnerScopedAndReturnsVersionsNeededForSplit() throws Exception {
        var f=fixture();var foreign=fixture();var a=source(f);var b=source(f);
        var result=as(f.owner(),()->times.createRound(f.farm(),"round",new RoundRequest(List.of(a.id(),b.id()),Map.of(a.id(),1L,b.id(),1L),LocalDate.of(2090,1,1),f.workerMember())));
        String route="/work-tasks/execution-rounds/"+result.round().id();
        mvc.perform(get(route).header("X-Farm-Id",f.farm()).with(user(principal(f.owner())))).andExpect(status().isOk()).andExpect(jsonPath("$.data.round.version").value(1)).andExpect(jsonPath("$.data.plans.length()").value(2));
        mvc.perform(get(route).header("X-Farm-Id",f.farm()).with(user(principal(f.worker())))).andExpect(status().isForbidden());
        mvc.perform(get(route).header("X-Farm-Id",foreign.farm()).with(user(principal(foreign.owner())))).andExpect(status().isNotFound());
    }
    @Test void availabilityRejectsInvalidBoundsAndForeignMemberWithoutLeaking() throws Exception {
        var f=fixture();var foreign=fixture();
        var request=get("/work-tasks/availability").header("X-Farm-Id",f.farm()).with(user(principal(f.owner())))
                .param("startsAt","2090-01-01T08:00").param("endsAt","2090-01-01T09:00").param("searchUntil","2090-01-02T08:00");
        mvc.perform(request.param("size","101")).andExpect(status().isBadRequest());
        mvc.perform(get("/work-tasks/availability").header("X-Farm-Id",f.farm()).with(user(principal(f.owner())))
                .param("startsAt","2090-01-01T08:00").param("endsAt","2090-01-01T09:00").param("searchUntil","2090-02-03T08:00")).andExpect(status().isBadRequest());
        mvc.perform(get("/work-tasks/availability").header("X-Farm-Id",f.farm()).with(user(principal(f.owner())))
                .param("startsAt","2090-01-01T08:00").param("endsAt","2090-01-01T09:00").param("searchUntil","2090-01-02T08:00").param("membershipId",foreign.workerMember().toString())).andExpect(status().isNotFound());
    }
    @Test void editingOneRoundChildDoesNotHideTheOtherOrTheFutureRecurrence() throws Exception {
        var f=fixture();var a=source(f);var b=source(f);
        as(f.owner(),()->times.createRound(f.farm(),"round",new RoundRequest(List.of(a.id(),b.id()),Map.of(a.id(),1L,b.id(),1L),LocalDate.of(2090,1,1),f.workerMember())));
        mvc.perform(get("/work-tasks/availability").header("X-Farm-Id",f.farm()).with(user(principal(f.owner())))
                .param("startsAt","2090-01-02T10:00").param("endsAt","2090-01-02T10:30").param("searchUntil","2090-01-02T12:00")
                .param("membershipId",f.workerMember().toString()).param("editingSourceType","FEEDING").param("editingSourceId",a.id().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].state").value("CONFLICT")).andExpect(jsonPath("$.data.items[0].nextFreeStart").value("2090-01-02T11:00:00"));
    }
}
