package com.smartcattle.core_service.domain.operations.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedStatus;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.CatalogStatus;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import com.smartcattle.core_service.domain.operations.shared.OperationsWrites.*;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetScope;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Status;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** Executes the real typed writer with JDBC as the only external boundary double. */
class OperationsTypedMutationTest {
    private final UUID farm=UUID.randomUUID(), id=UUID.randomUUID(), actor=UUID.randomUUID();
    private final UUID scope=UUID.randomUUID(), source=UUID.randomUUID(), member=UUID.randomUUID();
    private final LocalDateTime at=LocalDateTime.of(2090,1,2,8,30);
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final OperationsRepository repo=new OperationsRepository(jdbc,new ObjectMapper());

    @Test void feedTypeUpdateCanClearUnitConversionWithoutTouchingIdentityOrCreationMetadata() {
        repo.updateFeedType(farm,id,new FeedTypeWrite("Hay","bag",null,new BigDecimal("12.5"),FeedStatus.INACTIVE));
        var write=write();
        assertThat(write.sql()).isEqualTo("update feed_types set name=?,unit=?,kg_per_unit=?,reference_price=?,status=?,updated_at=? where farm_id=? and id=?");
        assertThat(Arrays.copyOfRange(write.args(),0,5)).containsExactly("Hay","bag",null,new BigDecimal("12.5"),"INACTIVE");
        assertThat(write.args()[5]).isInstanceOf(Timestamp.class);
        assertThat(Arrays.copyOfRange(write.args(),6,8)).containsExactly(farm,id);
    }

    @Test void feedingScheduleScopeSwitchClearsOldBarnAndPersistsNullableEndAndAssignee() {
        repo.updateFeedSchedule(farm,id,new FeedScheduleWrite(null,scope,source,new BigDecimal("12"),at.toLocalTime(),at.toLocalDate(),null,Frequency.DAILY,null));
        var write=write();
        assertThat(write.sql()).isEqualTo("update feeding_schedules set barn_id=?,production_batch_id=?,feed_type_id=?,planned_quantity=?,scheduled_time=?,start_date=?,end_date=?,frequency=?,assigned_membership_id=?,updated_at=? where farm_id=? and id=?");
        assertThat(Arrays.copyOfRange(write.args(),0,9)).containsExactly(null,scope,source,new BigDecimal("12"),at.toLocalTime(),at.toLocalDate(),null,"DAILY",null);
        assertThat(Arrays.copyOfRange(write.args(),10,12)).containsExactly(farm,id);
    }

    @Test void feedLogInsertKeepsHistoricalPriceMassCostAndOccurrenceSnapshots() {
        repo.insertFeedLog(farm,id,actor,new FeedLogWrite(scope,null,source,member,at,at.plusMinutes(10),
                new BigDecimal("2.5"),"bag",new BigDecimal("10.123456"),new BigDecimal("125"),new BigDecimal("25.308640"),"Actual"));
        var fields=inserted("daily_feed_logs");
        assertThat(fields).hasSize(18).containsEntry("id",id).containsEntry("farm_id",farm).containsEntry("created_by",actor)
                .containsEntry("fed_by",actor).containsEntry("work_task_id",null)
                .containsEntry("barn_id",scope).containsEntry("production_batch_id",null).containsEntry("feed_type_id",source)
                .containsEntry("schedule_id",member).containsEntry("occurrence_at",at).containsEntry("fed_at",at.plusMinutes(10))
                .containsEntry("quantity",new BigDecimal("2.5")).containsEntry("unit","bag").containsEntry("unit_price",new BigDecimal("10.123456"))
                .containsEntry("quantity_kg",new BigDecimal("125")).containsEntry("cost_amount",new BigDecimal("25.308640"))
                .containsEntry("note","Actual").containsEntry("status","ACTIVE");
    }

    @Test void careScheduleInsertPreservesCattleScopeAndLeavesTimingToWorkPlans() {
        repo.insertCareSchedule(farm,id,actor,new CareScheduleWrite(null,scope,"Inspect",at,Priority.HIGH,member));
        assertThat(inserted("care_schedules")).hasSize(10).containsEntry("id",id).containsEntry("farm_id",farm).containsEntry("created_by",actor)
                .containsEntry("barn_id",null).containsEntry("cattle_id",scope).containsEntry("task_content","Inspect")
                .containsEntry("scheduled_at",at).containsEntry("priority","HIGH").containsEntry("assigned_membership_id",member).containsEntry("status","PLANNED");
    }

    @Test void careRecordInsertKeepsActualResultAndSourceIdentity() {
        repo.insertCareRecord(farm,id,actor,new CareRecordWrite(null,scope,source,at,"Inspect","Healthy",null));
        assertThat(inserted("care_records")).hasSize(10).containsEntry("id",id).containsEntry("farm_id",farm).containsEntry("created_by",actor)
                .containsEntry("barn_id",null).containsEntry("cattle_id",scope).containsEntry("schedule_id",source).containsEntry("performed_at",at)
                .containsEntry("content","Inspect").containsEntry("result","Healthy").containsEntry("note",null);
    }

    @Test void medicationInsertPersistsInstructionsWithdrawalPeriodAndPrecisePrice() {
        repo.insertMedication(farm,id,new MedicationWrite("Antibiotic","Injection","ml","Use as directed",7,new BigDecimal("2.123456"),CatalogStatus.ACTIVE));
        assertThat(inserted("medications")).hasSize(9).containsEntry("id",id).containsEntry("farm_id",farm).containsEntry("name","Antibiotic")
                .containsEntry("dosage_form","Injection").containsEntry("unit","ml").containsEntry("basic_instructions","Use as directed")
                .containsEntry("withdrawal_period_days",7).containsEntry("reference_price",new BigDecimal("2.123456")).containsEntry("status","ACTIVE");
    }

    @Test void healthInsertPreservesObservedBusinessTimeAndOptionalFollowUp() {
        repo.insertHealthRecord(farm,id,actor,new HealthRecordWrite(scope,at,"Fever",new BigDecimal("39.25"),Severity.MODERATE,null,"Observe"));
        assertThat(inserted("health_records")).hasSize(10).containsEntry("id",id).containsEntry("farm_id",farm).containsEntry("created_by",actor)
                .containsEntry("cattle_id",scope).containsEntry("observed_at",at).containsEntry("symptoms","Fever").containsEntry("temperature",new BigDecimal("39.25"))
                .containsEntry("severity","MODERATE").containsEntry("follow_up",null).containsEntry("note","Observe");
    }

    @Test void treatmentInsertKeepsMedicationSnapshotIndependentOfFutureCatalogEdits() {
        repo.insertTreatment(farm,id,actor,new TreatmentWrite(scope,source,member,"Fever","2 ml",at,null,"Improving",new BigDecimal("2"),
                new BigDecimal("2.123456"),new BigDecimal("4.25"),"Antibiotic","ml","Injection","Use as directed",7));
        assertThat(inserted("treatment_records")).hasSize(19).containsEntry("id",id).containsEntry("farm_id",farm).containsEntry("created_by",actor)
                .containsEntry("cattle_id",scope).containsEntry("health_record_id",source).containsEntry("medication_id",member)
                .containsEntry("condition_description","Fever").containsEntry("dosage","2 ml").containsEntry("started_at",at).containsEntry("ended_at",null)
                .containsEntry("result","Improving").containsEntry("quantity_used",new BigDecimal("2")).containsEntry("unit_price",new BigDecimal("2.123456"))
                .containsEntry("cost_amount",new BigDecimal("4.25")).containsEntry("medication_name","Antibiotic").containsEntry("medication_unit","ml")
                .containsEntry("dosage_form","Injection").containsEntry("basic_instructions","Use as directed").containsEntry("withdrawal_period_days",7);
    }

    @Test void vaccinationScheduleInsertDoesNotInventDateOnlyWorkTiming() {
        repo.insertVaccinationSchedule(farm,id,actor,new VaccinationScheduleWrite(TargetScope.CATTLE,null,"Vaccine","LSD","2 ml",at.toLocalDate(),member,ScheduleStatus.PLANNED));
        assertThat(inserted("vaccination_schedules")).hasSize(11).containsEntry("id",id).containsEntry("farm_id",farm).containsEntry("created_by",actor)
                .containsEntry("target_scope","CATTLE").containsEntry("barn_id",null).containsEntry("vaccine_name","Vaccine").containsEntry("prevented_disease","LSD")
                .containsEntry("planned_dosage","2 ml").containsEntry("scheduled_date",at.toLocalDate()).containsEntry("assigned_membership_id",member).containsEntry("status","PLANNED");
    }

    @Test void vaccinationRecordInsertKeepsExecutionSessionAndActualVaccineLot() {
        UUID session=UUID.randomUUID();
        repo.insertVaccinationRecord(farm,id,actor,new VaccinationRecordWrite(scope,source,member,"Vaccine","2 ml",at,"LOT-1",null,"Done",session));
        assertThat(inserted("vaccination_records")).hasSize(13).containsEntry("id",id).containsEntry("farm_id",farm).containsEntry("created_by",actor)
                .containsEntry("cattle_id",scope).containsEntry("schedule_id",source).containsEntry("target_id",member).containsEntry("vaccine_name","Vaccine")
                .containsEntry("dosage","2 ml").containsEntry("vaccinated_at",at).containsEntry("vaccine_lot","LOT-1").containsEntry("reaction",null)
                .containsEntry("note","Done").containsEntry("execution_session_id",session);
    }

    @Test void sourceTaskInsertUsesOnlyItsTypedSourceAndRetainsCompletionSnapshot() {
        var types=new SourceType[]{SourceType.FEEDING,SourceType.CARE,SourceType.VACCINATION};
        var columns=new String[]{"feeding_schedule_id","care_schedule_id","vaccination_schedule_id"};
        for(int index=0;index<types.length;index++) {
            clearInvocations(jdbc);
            repo.insertSourceTask(farm,id,actor,new SourceRef(types[index],source),at,member,Status.COMPLETED,at.plusMinutes(20));
            assertThat(inserted("work_tasks")).hasSize(9).containsEntry("id",id).containsEntry("farm_id",farm).containsEntry("created_by",actor)
                    .containsEntry(columns[index],source).containsEntry("scheduled_at",at).containsEntry("assigned_membership_id",member)
                    .containsEntry("status","COMPLETED").containsEntry("progress_percent",100).containsEntry("completed_at",at.plusMinutes(20));
        }
    }

    @Test void sourceTaskWriterRejectsStandaloneBeforeAnySqlIsIssued() {
        assertThatThrownBy(()->repo.insertSourceTask(farm,id,actor,new SourceRef(SourceType.STANDALONE,source),at,member,Status.PLANNED,null))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc);
    }

    private record Write(String sql,Object[] args) { }
    private Write write() {
        var sql=ArgumentCaptor.forClass(String.class);var args=ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(sql.capture(),args.capture());
        return new Write(sql.getValue(),args.getValue());
    }
    private Map<String,Object> inserted(String table) {
        var write=write();
        assertThat(write.sql()).startsWith("insert into "+table+" (").endsWith(")");
        String[] columns=write.sql().substring(write.sql().indexOf('(')+1,write.sql().indexOf(')')).split(",");
        assertThat(write.args()).hasSize(columns.length);
        var fields=new LinkedHashMap<String,Object>();
        for(int index=0;index<columns.length;index++)fields.put(columns[index],write.args()[index]);
        return fields;
    }
}
