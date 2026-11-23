package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Real committed fixtures for races/sync, rollback fixtures for ordinary lifecycle tests. */
abstract class WorkTaskTestSupport {
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkTaskLifecycleService lifecycle;
    @Autowired PlatformTransactionManager transactions;
    record Fixture(UUID farm,UUID owner,UUID ownerMember,UUID worker,UUID workerMember) { }
    Fixture fixture() {
        UUID farm=UUID.randomUUID(),owner=UUID.randomUUID(),worker=UUID.randomUUID(),om=UUID.randomUUID(),wm=UUID.randomUUID();
        for(UUID user:List.of(owner,worker))jdbc.update("insert into users(id,username,email,password) values (?,?,?,'hash')",user,"wl_"+user,user+"@example.test");
        jdbc.update("insert into farms(id,name) values (?,'Work test')",farm);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FARM_OWNER','ACTIVE'),(?,?,?,'FIELD_WORKER','ACTIVE')",om,farm,owner,wm,farm,worker);
        return new Fixture(farm,owner,om,worker,wm);
    }
    <T> T as(UUID user,Supplier<T> action) {
        var priorRequest=RequestContextHolder.getRequestAttributes();var priorSecurity=SecurityContextHolder.getContext();
        var request=new ServletRequestAttributes(new MockHttpServletRequest());RequestContextHolder.setRequestAttributes(request);
        var security=SecurityContextHolder.createEmptyContext();security.setAuthentication(new UsernamePasswordAuthenticationToken(User.builder().id(user).enabled(true).build(),null,List.of()));
        SecurityContextHolder.setContext(security);
        try { return action.get(); }
        finally { request.requestCompleted();RequestContextHolder.setRequestAttributes(priorRequest);SecurityContextHolder.setContext(priorSecurity); }
    }
    WorkTask create(Fixture f) {
        return as(f.owner(),()->lifecycle.create(f.farm(),UUID.randomUUID().toString(),new CreateRequest("Inspect fence",null,
                LocalDateTime.of(2090,1,2,8,0),LocalDateTime.of(2090,1,2,9,0),Priority.NORMAL,f.workerMember(),LocalDateTime.of(2090,1,2,8,30))));
    }
    void cleanup(Fixture f) {
        // Exact UUIDs owned by this test only, never broad table cleanup.
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?",f.farm());
            for(String table:List.of("work_time_slots","work_time_plan_history","work_time_plans","work_execution_rounds"))jdbc.update("delete from "+table+" where farm_id=?",f.farm());
            for(String table:List.of("sync_push_receipts","sync_snapshots","sync_cursors","sync_change_logs","sync_farm_counters",
                    "cattle_command_receipts","operations_audit_logs","notifications","notification_deliveries","notification_events","work_tasks"))
                jdbc.update("delete from "+table+" where farm_id=?",f.farm());
            jdbc.update("delete from care_records where farm_id=?",f.farm());
            jdbc.update("delete from care_schedules where farm_id=?",f.farm());
            jdbc.update("delete from cattle_intake_records where farm_id=?",f.farm());
            jdbc.update("delete from cattle where farm_id=?",f.farm());
            jdbc.update("delete from barns where farm_id=?",f.farm());
            jdbc.update("delete from sync_devices where user_id in (?,?)",f.owner(),f.worker());
            jdbc.update("delete from notification_preferences where farm_membership_id in (?,?)",f.ownerMember(),f.workerMember());
            jdbc.update("delete from farm_memberships where farm_id=?",f.farm());
            jdbc.update("delete from farms where id=?",f.farm());
            jdbc.update("delete from users where id in (?,?)",f.owner(),f.worker());
        });
    }
}
