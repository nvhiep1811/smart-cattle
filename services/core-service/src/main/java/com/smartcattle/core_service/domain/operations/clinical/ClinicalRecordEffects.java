package com.smartcattle.core_service.domain.operations.clinical;

import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.expense.SourceExpenseService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationRepository;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationClinicalChangeService;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Effects of the same authorized clinical transaction, never a second command or background job. */
@Service
@RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
public class ClinicalRecordEffects {
    private final OperationsRepository operations;
    private final ClinicalRecordEffectsRepository repository;
    private final SourceExpenseService expenses;
    private final WorkService work;
    private final OperationsChangePublisher sync;
    private final VaccinationRepository vaccination;
    private final VaccinationClinicalChangeService verification;

    public void changed(UUID farm,ClinicalRecordKind kind,UUID id,UUID actor,String reason,boolean voided) {
        switch(kind) {
            case HEALTH -> { /* Original health notification is an immutable event; detail carries the current state. */ }
            case TREATMENT -> expenses.clinicalTreatmentChanged(farm,id,actor,reason,voided);
            case CARE -> care(farm,id,actor,reason,voided);
            case VACCINATION -> vaccination(farm,id,actor,reason,voided);
        }
    }
    private void care(UUID farm,UUID id,UUID actor,String reason,boolean voided) {
        CareRecord row=operations.getCareRecord(farm,id);
        if(voided&&row.scheduleId()!=null&&!repository.careHasActiveResult(farm,row.scheduleId())) {
            var schedule=operations.getCareSchedule(farm,row.scheduleId());
            if(schedule.status()!=ScheduleStatus.CANCELLED) {
                ScheduleStatus state=repository.careScopeActive(farm,id)?ScheduleStatus.PLANNED:ScheduleStatus.CANCELLED;
                operations.updateCareScheduleStatus(farm,schedule.id(),state);
                operations.audit(farm,actor,"ACTUAL_VOIDED",Table.CARE_SCHEDULE,schedule.id(),reason);
                sync.careSchedule(actor,operations.getCareSchedule(farm,schedule.id()));
                // Existing timing policy returns REPLAN_REQUIRED instead of acquiring a released past slot.
                work.occurrence(farm,schedule.id(),false,schedule.scheduledAt(),schedule.assignedMembershipId(),actor,state.name());
            }
        }
        sync.careRecord(actor,row);
    }
    private void vaccination(UUID farm,UUID id,UUID actor,String reason,boolean voided) {
        VaccinationRecord row=operations.getVaccinationRecord(farm,id);
        verification.changed(farm,id,actor,reason,voided);
        if(voided&&row.targetId()!=null) {
            var target=operations.getVaccinationTarget(farm,row.targetId());
            var schedule=operations.getVaccinationSchedule(farm,row.scheduleId());
            boolean pending=schedule.status()!=VaccinationDtos.ScheduleStatus.CANCELLED&&target.selected()&&repository.vaccinationCattleActive(farm,id);
            operations.updateVaccinationTargetStatus(farm,target.id(),pending?VaccinationDtos.TargetStatus.PENDING:VaccinationDtos.TargetStatus.SKIPPED,
                    pending?null:"Actual voided; source is cancelled or cattle/target is inactive");
            sync.vaccinationTarget(actor,operations.getVaccinationTarget(farm,target.id()));
            if(schedule.status()!=VaccinationDtos.ScheduleStatus.CANCELLED) {
                var state=vaccination.aggregate(farm,schedule.id());
                operations.updateVaccinationScheduleStatus(farm,schedule.id(),state);
                sync.vaccinationSchedule(actor,operations.getVaccinationSchedule(farm,schedule.id()));
                // Source progress and aggregate work state differ, as in VaccinationService.progress.
                // Reopen completed work through PLANNED so progress/timing are reset consistently.
                work.vaccinationProgress(farm,schedule.id(),schedule.scheduledDate().atStartOfDay(),schedule.assignedMembershipId(),actor,
                        state==VaccinationDtos.ScheduleStatus.COMPLETED?"COMPLETED":"PLANNED");
            }
        }
        sync.vaccinationRecord(actor,row);
    }
}
