package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.*;
import com.smartcattle.core_service.domain.operations.expense.SourceExpenseService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseService;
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
    private final com.smartcattle.core_service.domain.operations.healthcase.HealthSignBook signBook;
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
            boolean unitChanged=!unit.equals(old.unit());
            if(unitChanged) {
                available(!stock.isTracked(farm,StockItemKind.MEDICATION,id),"Tracked medication cannot change unit");
            }
            if(!unitChanged && r.referencePrice()!=null && old.referencePrice()!=null && old.referencePrice().signum()>0
                    && !Boolean.TRUE.equals(r.confirmPriceJump())) {
                if(com.smartcattle.core_service.domain.operations.shared.PriceJump.beyond(old.referencePrice(),r.referencePrice()))
                    throw com.smartcattle.core_service.domain.operations.shared.PriceJump.unconfirmed(
                            old.referencePrice(),r.referencePrice(),"previous price");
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
            var triage=field&&(!r.signs().isEmpty()||r.temperature()!=null)?signBook.triage(farm,r.signs(),r.temperature()):null;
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
    /**
     * What was seen of a cow at its intake, written once the owner accepts the intake: a healthy cow's temperature is a
     * check, a cow showing signs (the farm's or ones typed for it) opens its case. It rings no one: the owner is accepting.
     */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public UUID intakeReading(UUID farm,UUID actor,UUID cattle,java.time.LocalDateTime at,java.math.BigDecimal temperature,
            boolean healthy,java.util.List<String> signs,java.util.List<String> otherSigns) {
        return acceptedReading(farm,actor,cattle,at,temperature,healthy,signs,otherSigns,null,"Khám lúc nhập");
    }
    /**
     * A worker's readings the owner accepted (an intake's cow, or "Cập nhật thông số"), written as the worker's at the
     * time they were taken: a temperature with nothing seen is a check, signs open the cow's case. It rings no one: the
     * owner is accepting. heading starts the record's symptoms line, which says what the worker said and no more: the
     * signs, "sốt", "khoẻ" when they gave Khoẻ (healthy TRUE), "không khoẻ" when other signs of illness were seen (a
     * skin the AI suspects, weight lost: healthy FALSE), else "đo nhiệt" ("Khám lúc nhập: khoẻ").
     */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public UUID acceptedReading(UUID farm,UUID actor,UUID cattle,java.time.LocalDateTime at,java.math.BigDecimal temperature,
            Boolean healthy,java.util.List<String> signs,java.util.List<String> otherSigns,String note,String heading) {
        var triage=signBook.triage(farm,signs,temperature);
        String seen=String.join(", ",java.util.stream.Stream.of(signBook.labels(farm,signs),String.join(", ",otherSigns))
                .filter(s->!s.isBlank()).toList());
        boolean check=seen.isEmpty()&&triage.level().equals("NOTE");
        Severity severity=Severity.valueOf(triage.severity());
        UUID id=UUID.randomUUID();
        repo.insertHealthRecord(farm,id,actor,new HealthRecordWrite(cattle,at,heading+": "+(!seen.isEmpty()?seen:!check?"sốt":Boolean.TRUE.equals(healthy)?"khoẻ":Boolean.FALSE.equals(healthy)?"không khoẻ":"đo nhiệt"),
                temperature,severity,null,note));
        if(check) cases.measured(farm,cattle,id);
        else cases.observed(farm,cattle,id,severity.name(),at,actor,triage,signs,null,null);
        repo.audit(farm,actor,"CREATE",HEALTH_RECORD,id,null);
        return id;
    }
    /**
     * Urgent readings sent at once (design: khẩn cấp và điểm nhân viên, mục 4.3), written now as the worker's: they open
     * or join the cow's case, at least watched, and separate it (MOVED into the isolation barn, IN_PLACE when none has
     * room, null when it is in one already). symptoms is the line the owner reads. Returns the case.
     */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public UUID urgentReading(UUID farm,UUID actor,UUID cattle,java.time.LocalDateTime at,java.math.BigDecimal temperature,
            java.util.List<String> signs,String symptoms,String note,String separation,UUID isolationBarn) {
        var triage=signBook.triage(farm,signs,temperature);
        Severity severity=triage.level().equals("NOTE")?Severity.MODERATE:Severity.valueOf(triage.severity());
        UUID id=UUID.randomUUID();
        repo.insertHealthRecord(farm,id,actor,new HealthRecordWrite(cattle,at,"Cập nhật thông số khẩn: "+symptoms,temperature,severity,null,note));
        UUID caseId=cases.observed(farm,cattle,id,severity.name(),at,actor,triage,signs,separation,isolationBarn);
        repo.audit(farm,actor,"CREATE",HEALTH_RECORD,id,null);
        return caseId;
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
