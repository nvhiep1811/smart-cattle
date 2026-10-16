package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.*;
import com.smartcattle.core_service.domain.operations.expense.SourceExpenseService;
import com.smartcattle.core_service.domain.notifications.repository.HealthNotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.values;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;

@Service @RequiredArgsConstructor
public class HealthService {
    private final OperationsRepository repo;
    private final HealthRepository health;
    private final CattleCommandGuard guard;
    private final SourceExpenseService expenses;
    private final HealthNotificationRepository notifications;
    @Transactional public Medication createMedication(UUID farm,String key,MedicationRequest r) {
        return guard.execute(farm,true,"POST","/medications",key,r,Medication.class,()->{
            UUID id=UUID.randomUUID();
            repo.insert(MEDICATION,values("id",id,"farm_id",farm,"name",r.name().trim(),"dosage_form",r.dosageForm().trim(),
                    "unit",r.unit().trim(),"basic_instructions",r.basicInstructions().trim(),"withdrawal_period_days",r.withdrawalPeriodDays(),
                    "reference_price",r.referencePrice(),"status",r.status()==null?"ACTIVE":r.status().name()));
            repo.audit(farm,guard.authorize(farm,true),"CREATE",MEDICATION,id,null);
            return repo.get(MEDICATION,farm,id,Medication.class);
        });
    }
    @Transactional public Medication patchMedication(UUID farm,UUID id,String key,MedicationPatch r) {
        return guard.execute(farm,true,"PATCH","/medications/"+id,key,r,Medication.class,()->{
            var old=repo.get(MEDICATION,farm,id,Medication.class);
            repo.update(MEDICATION,farm,id,values("name",text(r.name(),old.name()),"dosage_form",text(r.dosageForm(),old.dosageForm()),
                    "unit",text(r.unit(),old.unit()),"basic_instructions",text(r.basicInstructions(),old.basicInstructions()),
                    "withdrawal_period_days",r.withdrawalPeriodDays()==null?old.withdrawalPeriodDays():r.withdrawalPeriodDays(),
                    "reference_price",r.referencePrice()==null?old.referencePrice():r.referencePrice(),
                    "status",r.status()==null?old.status().name():r.status().name(),"updated_at",Timestamp.from(Instant.now())));
            repo.audit(farm,guard.authorize(farm,true),"UPDATE",MEDICATION,id,null);return repo.get(MEDICATION,farm,id,Medication.class);
        });
    }
    private static String text(String requested,String old) {
        if(requested==null)return old;valid(!requested.isBlank(),"Catalog text must not be blank");return requested.trim();
    }
    @Transactional public HealthRecord createHealth(UUID farm,String key,HealthRequest r) {
        return guard.execute(farm,false,"POST","/health-records",key,r,HealthRecord.class,()->{
            health.actualCattle(farm,r.cattleId(),r.observedAt());UUID id=UUID.randomUUID(),actor=guard.authorize(farm,false);
            repo.insert(HEALTH_RECORD,values("id",id,"farm_id",farm,"cattle_id",r.cattleId(),"observed_at",r.observedAt(),
                    "symptoms",r.symptoms().trim(),"temperature",r.temperature(),"severity",r.severity().name(),"follow_up",r.followUp(),"note",r.note(),"created_by",actor));
            repo.audit(farm,actor,"CREATE",HEALTH_RECORD,id,null);
            notifications.recorded(farm,id);
            return repo.get(HEALTH_RECORD,farm,id,HealthRecord.class);
        });
    }
    @Transactional public TreatmentRecord createTreatment(UUID farm,String key,TreatmentRequest r) {
        return guard.execute(farm,false,"POST","/treatment-records",key,r,TreatmentRecord.class,()->{
            health.actualCattle(farm,r.cattleId(),r.startedAt());
            if(r.endedAt()!=null) {health.actualCattle(farm,r.cattleId(),r.endedAt());valid(!r.endedAt().isBefore(r.startedAt()),"Treatment end precedes start");}
            if(r.healthRecordId()!=null)valid(repo.get(HEALTH_RECORD,farm,r.healthRecordId(),HealthRecord.class).cattleId().equals(r.cattleId()),"Health record must reference same cattle");
            Medication med=r.medicationId()==null?null:repo.get(MEDICATION,farm,r.medicationId(),Medication.class);
            if(med==null)valid(r.quantityUsed()==null&&r.unitPrice()==null,"No medication cost without medication");
            else {available(med.status()==CatalogStatus.ACTIVE,"Medication is inactive");valid(r.quantityUsed()!=null&&r.quantityUsed().signum()>0,"Medication requires quantityUsed > 0");}
            var price=med==null?null:r.unitPrice()==null?med.referencePrice():r.unitPrice();
            var cost=price==null?null:r.quantityUsed().multiply(price).setScale(2,RoundingMode.HALF_UP);
            UUID id=UUID.randomUUID(),actor=guard.authorize(farm,false);
            repo.insert(TREATMENT_RECORD,values("id",id,"farm_id",farm,"cattle_id",r.cattleId(),"health_record_id",r.healthRecordId(),"medication_id",r.medicationId(),
                    "condition_description",r.conditionDescription().trim(),"dosage",r.dosage().trim(),"started_at",r.startedAt(),"ended_at",r.endedAt(),"result",r.result(),
                    "quantity_used",r.quantityUsed(),"unit_price",price,"cost_amount",cost,"medication_name",med==null?null:med.name(),"medication_unit",med==null?null:med.unit(),
                    "dosage_form",med==null?null:med.dosageForm(),"basic_instructions",med==null?null:med.basicInstructions(),"withdrawal_period_days",med==null?null:med.withdrawalPeriodDays(),"created_by",actor));
            repo.audit(farm,actor,"CREATE",TREATMENT_RECORD,id,null);
            expenses.treatment(farm,id,actor);
            return repo.get(TREATMENT_RECORD,farm,id,TreatmentRecord.class);
        });
    }
    @Transactional(readOnly=true) public PageResponse<Medication> medications(UUID farm,int page,int size) {
        return list(farm,page,size,MEDICATION,Medication.class);
    }
    @Transactional(readOnly=true) public Medication getMedication(UUID farm,UUID id) {
        return get(farm,id,MEDICATION,Medication.class);
    }
    @Transactional(readOnly=true) public PageResponse<HealthRecord> healthRecords(UUID farm,int page,int size) {
        return list(farm,page,size,HEALTH_RECORD,HealthRecord.class);
    }
    @Transactional(readOnly=true) public HealthRecord getHealthRecord(UUID farm,UUID id) {
        return get(farm,id,HEALTH_RECORD,HealthRecord.class);
    }
    @Transactional(readOnly=true) public PageResponse<TreatmentRecord> treatments(UUID farm,int page,int size) {
        return list(farm,page,size,TREATMENT_RECORD,TreatmentRecord.class);
    }
    @Transactional(readOnly=true) public TreatmentRecord getTreatment(UUID farm,UUID id) {
        return get(farm,id,TREATMENT_RECORD,TreatmentRecord.class);
    }
    @Transactional(readOnly=true) public <T> T get(UUID farm,UUID id,OperationsRepository.Table table,Class<T> type) {
        guard.authorize(farm,false);return repo.get(table,farm,id,type);
    }
    @Transactional(readOnly=true) public <T> PageResponse<T> list(UUID farm,int page,int size,OperationsRepository.Table table,Class<T> type) {
        guard.authorize(farm,false);return repo.list(table,farm,page,size,null,type);
    }
}
