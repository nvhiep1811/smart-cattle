package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.MaterializeRepository;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.care.CareDtos.SchedulePatch;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.auth.entity.User;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.mock.web.MockHttpServletRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class WorkTaskSourceLifecycleTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkService work;
    @Autowired MaterializeRepository materializer;
    @Autowired CareService careService;
    UUID user, farm, member, barn, care, vaccine, feed, feedType;
    final LocalDateTime at=LocalDateTime.of(2090,1,2,8,0);

    @BeforeEach void fixture() {
        user=UUID.randomUUID();farm=UUID.randomUUID();member=UUID.randomUUID();barn=UUID.randomUUID();
        care=UUID.randomUUID();vaccine=UUID.randomUUID();feed=UUID.randomUUID();feedType=UUID.randomUUID();
        jdbc.update("insert into users(id,username,email,password) values (?,?,?,'hash')",user,"work_"+user,user+"@example.test");
        jdbc.update("insert into farms(id,name) values (?,'Work lifecycle test')",farm);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FARM_OWNER','ACTIVE')",member,farm,user);
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Barn',10,'ACTIVE')",barn,farm);
        jdbc.update("""
                insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by)
                values (?,?,?,'Inspect',?,'NORMAL',?,'PLANNED',?)
                """,care,farm,barn,at,member,user);
        jdbc.update("""
                insert into vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,assigned_membership_id,status,created_by)
                values (?,?,'FARM','Vaccine','Disease','Dose',?,?,'PLANNED',?)
                """,vaccine,farm,at.toLocalDate(),member,user);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Hay','kg',1,'ACTIVE')",feedType,farm);
        jdbc.update("""
                insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,frequency,assigned_membership_id,status,created_by)
                values (?,?,?,?,1,?,?,'DAILY',?,'PLANNED',?)
                """,feed,farm,barn,feedType,at.toLocalTime(),at.toLocalDate(),member,user);
        jdbc.queryForObject("select id from farms where id=? for update",UUID.class,farm);
    }
    private UUID task(String sourceColumn, UUID source) {
        return jdbc.queryForObject("select id from work_tasks where farm_id=? and "+sourceColumn+"=?",UUID.class,farm,source);
    }
    private Map<String,Object> row(UUID id) { return jdbc.queryForMap("select * from work_tasks where id=?",id); }
    private void started(UUID id) {
        jdbc.update("update work_tasks set status='IN_PROGRESS',progress_percent=40,progress_note='Observed',started_at=?,version=1 where id=?",at,id);
    }
    private int events() { return jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?",Integer.class,farm); }

    @Test void partialVaccinationAndNoopReconciliationPreserveExecutionAndVersion() {
        work.vaccinationProgress(farm,vaccine,at,member,user,"PLANNED");
        UUID id=task("vaccination_schedule_id",vaccine);started(id);var before=row(id);int events=events();
        work.vaccinationProgress(farm,vaccine,at,member,user,"PLANNED");
        assertThat(row(id)).isEqualTo(before);assertThat(events()).isEqualTo(events);
    }
    @Test void sourceCompletionAndGenuineReopenAdvanceVersionOnceAndClearExecution() {
        work.occurrence(farm,care,false,at,member,user,"PLANNED");
        UUID id=task("care_schedule_id",care);started(id);
        work.occurrence(farm,care,false,at,member,user,"COMPLETED");
        assertThat(row(id)).containsEntry("progress_percent",100).containsEntry("version",2L);
        assertThat(row(id).get("completed_at")).isNotNull();
        var completed=row(id);work.occurrence(farm,care,false,at,member,user,"COMPLETED");
        assertThat(row(id)).isEqualTo(completed);
        work.occurrence(farm,care,false,at,member,user,"PLANNED");
        assertThat(row(id)).containsEntry("status","PLANNED").containsEntry("progress_percent",0).containsEntry("version",3L)
                .containsEntry("progress_note",null).containsEntry("started_at",null).containsEntry("completed_at",null);
    }
    @Test void sourceCancellationIncludesStartedTasks() {
        work.occurrence(farm,care,false,at,member,user,"PLANNED");UUID id=task("care_schedule_id",care);started(id);
        work.cancelPending(farm,care,false,user);
        assertThat(row(id)).containsEntry("status","CANCELLED").containsEntry("version",2L);
        var cancelled=row(id);work.cancelPending(farm,care,false,user);assertThat(row(id)).isEqualTo(cancelled);
    }
    @Test void changedVaccinationTimeResetsProgressAndAuditsPreviousNote() {
        work.vaccinationProgress(farm,vaccine,at,member,user,"PLANNED");UUID id=task("vaccination_schedule_id",vaccine);started(id);
        work.vaccinationProgress(farm,vaccine,at.plusDays(1),member,user,"PLANNED");
        assertThat(row(id)).containsEntry("status","PLANNED").containsEntry("progress_percent",0).containsEntry("version",2L)
                .containsEntry("progress_note",null).containsEntry("started_at",null);
        assertThat(jdbc.queryForList("select detail from operations_audit_logs where source_id=?",String.class,id))
                .anyMatch(s->s.contains("Observed")&&s.contains("40"));
    }
    @Test void completedVaccinationCannotRewriteHistoricalAssignmentOrDate() {
        work.vaccinationProgress(farm,vaccine,at,member,user,"COMPLETED");
        UUID id=task("vaccination_schedule_id",vaccine);var before=row(id);
        assertThatThrownBy(()->work.vaccinationProgress(farm,vaccine,at.plusDays(1),member,user,"COMPLETED"))
                .isInstanceOf(AppException.class);
        assertThat(row(id)).isEqualTo(before);
        UUID otherUser=UUID.randomUUID(),otherMember=UUID.randomUUID();
        jdbc.update("insert into users(id,username,email,password) values (?,?,?,'hash')",otherUser,"work_"+otherUser,otherUser+"@example.test");
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",otherMember,farm,otherUser);
        assertThatThrownBy(()->work.vaccinationProgress(farm,vaccine,at,otherMember,user,"COMPLETED"))
                .isInstanceOf(AppException.class);
        assertThat(row(id)).isEqualTo(before);
    }
    @Test void cancellingVaccinationCannotAttributeOldProgressToNewAssignee() {
        work.vaccinationProgress(farm,vaccine,at,member,user,"PLANNED");
        UUID id=task("vaccination_schedule_id",vaccine);started(id);var before=row(id);
        UUID otherUser=UUID.randomUUID(),otherMember=UUID.randomUUID();
        jdbc.update("insert into users(id,username,email,password) values (?,?,?,'hash')",otherUser,"work_"+otherUser,otherUser+"@example.test");
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",otherMember,farm,otherUser);
        assertThatThrownBy(()->work.vaccinationProgress(farm,vaccine,at,otherMember,user,"CANCELLED"))
                .isInstanceOf(AppException.class);
        assertThat(row(id)).isEqualTo(before);
    }
    @Test void feedingPatchKeepsStartedExecutionUntilRealAssignmentOrTimeChange() {
        work.occurrence(farm,feed,true,at,member,user,"PLANNED");UUID id=task("feeding_schedule_id",feed);started(id);
        var schedule=new ScheduleRequest(barn,null,feedType,BigDecimal.ONE,at.toLocalTime(),at.toLocalDate(),null,Frequency.DAILY,member);
        var before=row(id);work.reconcileFeedingPatch(farm,feed,schedule,at.minusDays(1),user);
        assertThat(row(id)).isEqualTo(before);
        var later=new ScheduleRequest(barn,null,feedType,BigDecimal.ONE,at.plusHours(1).toLocalTime(),at.toLocalDate(),null,Frequency.DAILY,member);
        work.reconcileFeedingPatch(farm,feed,later,at.minusDays(1),user);
        assertThat(row(id)).containsEntry("status","CANCELLED").containsEntry("version",2L);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and status='PLANNED' and progress_percent=0 and version=0",Integer.class,farm)).isEqualTo(1);
    }
    @Test void materializationIsInsertOnlyAndRecordsCompletedStateWithoutInventingActuals() {
        work.occurrence(farm,care,false,at,member,user,"PLANNED");UUID id=task("care_schedule_id",care);started(id);
        var source=new MaterializeRepository.Source(care,false,at.toLocalDate(),at.toLocalDate(),at.toLocalTime(),member);
        var before=row(id);assertThat(materializer.insertMissing(farm,source,at,user)).isNull();assertThat(row(id)).isEqualTo(before);
        jdbc.update("insert into care_records(id,farm_id,barn_id,schedule_id,performed_at,content,result,created_by) values (?,?,?,?,?,'Inspection','Done',?)",
                UUID.randomUUID(),farm,barn,care,at,user);
        UUID completed=materializer.insertMissing(farm,source,at.plusDays(1),user);
        assertThat(row(completed)).containsEntry("status","COMPLETED").containsEntry("progress_percent",100).containsEntry("version",0L);
        assertThat(row(completed).get("completed_at")).isNotNull();
        assertThat(jdbc.queryForObject("select count(*) from care_records where farm_id=?",Integer.class,farm)).isEqualTo(1);
    }
    @Test void exhaustedVersionRejectsWithoutMutatingTaskOrPublishing() {
        work.occurrence(farm,care,false,at,member,user,"PLANNED");UUID id=task("care_schedule_id",care);
        jdbc.update("update work_tasks set version=? where id=?",Long.MAX_VALUE,id);var before=row(id);int events=events();
        assertThatThrownBy(()->work.occurrence(farm,care,false,at,member,user,"COMPLETED")).isInstanceOf(AppException.class);
        assertThat(row(id)).isEqualTo(before);assertThat(events()).isEqualTo(events);
    }
    @Test void editingOnlyCareDescriptionMustNotCancelAndRestartWork() {
        jdbc.update("insert into cattle(id,farm_id,code,breed,sex,birth_date,barn_id) values (?,?,'Cow','Brahman','MALE','2024-01-01',?)",UUID.randomUUID(),farm,barn);
        work.occurrence(farm,care,false,at,member,user,"PLANNED");UUID id=task("care_schedule_id",care);started(id);
        var before=row(id);int events=events();
        var request=new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(request);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                User.builder().id(user).enabled(true).build(),null,List.of()));
        try {
            careService.patchSchedule(farm,care,UUID.randomUUID().toString(),new SchedulePatch(null,null,"Updated inspection",null,null,null,null));
            assertThat(row(id)).isEqualTo(before);
            assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=? and entity_type='WORK_TASK'",Integer.class,farm)).isEqualTo(events);
        } finally { SecurityContextHolder.clearContext();request.requestCompleted();RequestContextHolder.resetRequestAttributes(); }
    }
}
