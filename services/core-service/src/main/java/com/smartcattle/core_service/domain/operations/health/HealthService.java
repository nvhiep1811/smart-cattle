package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.*;
import com.smartcattle.core_service.domain.operations.expense.SourceExpenseService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSigns;
import com.smartcattle.core_service.domain.notifications.api.HealthNotifications;
import com.smartcattle.core_service.domain.operations.shared.OperationsWrites.*;
import com.smartcattle.core_service.domain.operations.stock.StockDtos.StockItemKind;
import com.smartcattle.core_service.domain.operations.stock.StockService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.RoundingMode;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;

@Service @RequiredArgsConstructor
public class HealthService {
    private final OperationsRepository repo;
    private final HealthRepository health;
    private final FarmCommandGuard guard;
    private final SourceExpenseService expenses;
    private final HealthNotifications notifications;
    private final HealthCaseService cases;
    private final StockService stock;
    @Transactional public Medication createMedication(UUID farm,String key,MedicationRequest r) {
        return guard.execute(farm,true,"POST","/medications",key,r,Medication.class,()->{
            UUID id=UUID.randomUUID();
            repo.insertMedication(farm,id,new MedicationWrite(r.name().trim(),r.dosageForm().trim(),r.unit().trim(),r.basicInstructions().trim(),r.withdrawalPeriodDays(),r.referencePrice(),r.status()==null?CatalogStatus.ACTIVE:r.status()));
            repo.audit(farm,guard.authorize(farm,true),"CREATE",MEDICATION,id,null);
            return repo.getMedication(farm,id);
        });
    }
    @Transactional public Medication patchMedication(UUID farm,UUID id,String key,MedicationPatch r) {
        return guard.execute(farm,true,"PATCH","/medications/"+id,key,r,Medication.class,()->{
            var old=repo.getMedication(farm,id);
            String unit=text(r.unit(),old.unit());
            if(!unit.equals(old.unit())) {
                available(!stock.isTracked(farm,StockItemKind.MEDICATION,id),"Tracked medication cannot change unit");
            }
            repo.updateMedication(farm,id,new MedicationWrite(text(r.name(),old.name()),text(r.dosageForm(),old.dosageForm()),unit,text(r.basicInstructions(),old.basicInstructions()),r.withdrawalPeriodDays()==null?old.withdrawalPeriodDays():r.withdrawalPeriodDays(),r.referencePrice()==null?old.referencePrice():r.referencePrice(),r.status()==null?old.status():r.status()));
            repo.audit(farm,guard.authorize(farm,true),"UPDATE",MEDICATION,id,null);return repo.getMedication(farm,id);
        });
    }
    private static String text(String requested,String old) {
        if(requested==null)return old;valid(!requested.isBlank(),"Catalog text must not be blank");return requested.trim();
    }
    @Transactional public HealthRecord createHealth(UUID farm,String key,HealthRequest r) {
        return guard.execute(farm,false,"POST","/health-records",key,r,HealthRecord.class,()->{
            health.actualCattle(farm,r.cattleId(),r.observedAt());UUID id=UUID.randomUUID(),actor=guard.authorize(farm,false);
            // The field app's picked signs (even none) are triaged by the server with the temperature; their severity
            // replaces a typed one.
            boolean field=r.signs()!=null;
            var triage=field&&(!r.signs().isEmpty()||r.temperature()!=null)?HealthSigns.triage(r.signs(),r.temperature()):null;
            Severity severity=triage==null?r.severity():Severity.valueOf(triage.severity());
            // A check: nothing picked, nothing noted, no fever. It is kept as a reading, not a report: it opens no case
            // and reopens no recovered one (it joins an open case as its follow-up), and it does not ring the owner.
            boolean check=triage!=null&&r.signs().isEmpty()&&(r.note()==null||r.note().isBlank())&&triage.level().equals("NOTE");
            valid(severity!=null,"Severity or signs are required");
            valid(r.separation()==null||triage!=null&&triage.level().equals("PULL"),"Separate a cow only when the report pulls it out");
            valid(r.separation()==null||!r.separation().mode().equals("MOVED")||r.separation().toBarnId()!=null,"Name the isolation barn");
            repo.insertHealthRecord(farm,id,actor,new HealthRecordWrite(r.cattleId(),r.observedAt(),r.symptoms().trim(),r.temperature(),severity,r.followUp(),r.note()));
            if(check) {
                cases.measured(farm,r.cattleId(),id);
                repo.audit(farm,actor,"CREATE",HEALTH_RECORD,id,null);
                return repo.getHealthRecord(farm,id);
            }
            cases.observed(farm,r.cattleId(),id,severity.name(),r.observedAt(),actor,triage,r.signs(),
                    r.separation()==null?null:r.separation().mode(),r.separation()==null?null:r.separation().toBarnId());
            repo.audit(farm,actor,"CREATE",HEALTH_RECORD,id,null);
            notifications.recorded(farm,id);
            return repo.getHealthRecord(farm,id);
        });
    }
    @Transactional public TreatmentRecord createTreatment(UUID farm,String key,TreatmentRequest r) {
        return guard.execute(farm,false,"POST","/treatment-records",key,r,TreatmentRecord.class,()->{
            health.actualCattle(farm,r.cattleId(),r.startedAt());
            if(r.endedAt()!=null) {health.actualCattle(farm,r.cattleId(),r.endedAt());valid(!r.endedAt().isBefore(r.startedAt()),"Treatment end precedes start");}
            if(r.healthRecordId()!=null) {
                var observation=repo.getHealthRecord(farm,r.healthRecordId());
                valid(observation.cattleId().equals(r.cattleId()),"Health record must reference same cattle");
                available("ACTIVE".equals(observation.recordStatus()),"Voided health observation cannot receive a new treatment");
            }
            Medication med=r.medicationId()==null?null:repo.getMedication(farm,r.medicationId());
            if(med==null)valid(r.quantityUsed()==null&&r.unitPrice()==null,"No medication cost without medication");
            else {available(med.status()==CatalogStatus.ACTIVE,"Medication is inactive");valid(r.quantityUsed()!=null&&r.quantityUsed().signum()>0,"Medication requires quantityUsed > 0");}
            var price=med==null?null:r.unitPrice()==null?med.referencePrice():r.unitPrice();
            var cost=price==null?null:r.quantityUsed().multiply(price).setScale(2,RoundingMode.HALF_UP);
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,false);
            repo.insertTreatment(farm,id,actor,new TreatmentWrite(r.cattleId(),r.healthRecordId(),r.medicationId(),r.conditionDescription().trim(),r.dosage().trim(),r.startedAt(),r.endedAt(),r.result(),r.quantityUsed(),price,cost,med==null?null:med.name(),med==null?null:med.unit(),med==null?null:med.dosageForm(),med==null?null:med.basicInstructions(),med==null?null:med.withdrawalPeriodDays()));
            cases.treated(farm,r.cattleId(),id,r.startedAt(),r.endedAt(),med==null?null:med.withdrawalPeriodDays(),actor);
            stock.recordTreatmentIssue(farm,r.medicationId(),r.quantityUsed(),id,actor);
            repo.audit(farm,actor,"CREATE",TREATMENT_RECORD,id,null);
            expenses.treatment(farm,id,actor);
            return repo.getTreatmentRecord(farm,id);
        });
    }
    @Transactional(readOnly=true) public PageResponse<Medication> medications(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.listMedications(farm,page,size);
    }
    @Transactional(readOnly=true) public Medication getMedication(UUID farm,UUID id) {
        guard.authorize(farm,false);return repo.getMedication(farm,id);
    }
    @Transactional(readOnly=true) public PageResponse<HealthRecord> healthRecords(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.listHealthRecords(farm,page,size);
    }
    @Transactional(readOnly=true) public HealthRecord getHealthRecord(UUID farm,UUID id) {
        guard.authorize(farm,false);return repo.getHealthRecord(farm,id);
    }
    @Transactional(readOnly=true) public PageResponse<TreatmentRecord> treatments(UUID farm,int page,int size) {
        guard.authorize(farm,false);return repo.listTreatmentRecords(farm,page,size);
    }
    @Transactional(readOnly=true) public TreatmentRecord getTreatment(UUID farm,UUID id) {
        guard.authorize(farm,false);return repo.getTreatmentRecord(farm,id);
    }
}
