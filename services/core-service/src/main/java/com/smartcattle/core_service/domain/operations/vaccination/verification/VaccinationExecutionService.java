package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.RecordRequest;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.CreateSession;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.EvidenceMode;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.OpenSession;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Policy;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.VACCINATION_RECORD;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.VACCINATION_SCHEDULE;

@Service
@RequiredArgsConstructor
public class VaccinationExecutionService {
    private final VaccinationExecutionRepository repository;
    private final CattleCommandGuard guard;
    private final OperationsRepository operations;
    private final OperationsPolicy policy;
    private final TenantContext tenant;
    private final AttachmentProperties attachments;
    private final VaccinationSessionAccess access;

    @Transactional public SessionView create(UUID farm,String key,CreateSession request) {
        guard.lock(farm,true);access.requireOwner(farm);
        return guard.execute(farm,true,"POST","/vaccination-execution-sessions",key,request,SessionView.class,()->{
            valid(request.productCode()!=null&&!request.productCode().isBlank()&&request.productCode().length()<=100,"Product code is required");
            valid(request.vaccineName()!=null&&!request.vaccineName().isBlank()&&request.vaccineName().length()<=150,"Vaccine name is required");
            valid(request.doseDefinition()!=null&&!request.doseDefinition().isBlank()&&request.doseDefinition().length()<=500,"Dose definition is required");
            var snapshot=request.policy()==null?new Policy(EvidenceMode.BASIC,10):request.policy();
            valid(snapshot.mode()!=null&&snapshot.samplePercent()>=1&&snapshot.samplePercent()<=100,"Invalid session policy");
            policy.assignee(farm,request.assignedMembershipId());
            schedule(farm,request.scheduleId(),request.assignedMembershipId(),request.vaccineName().trim());
            return repository.insert(farm,guard.authorize(farm,true),request,snapshot);
        });
    }
    @Transactional public SessionView open(UUID farm,UUID session,String key,OpenSession request) {
        guard.lock(farm,true);access.requireOwner(farm);
        return guard.execute(farm,true,"POST","/vaccination-execution-sessions/"+session+"/open",key,request,SessionView.class,()->{
            var row=repository.get(farm,session,true);
            available(row.version()==request.expectedVersion(),"Session version changed");
            available(row.status()==SessionStatus.DRAFT,"Only draft sessions may be opened");
            available(row.policy().mode()==EvidenceMode.BASIC || attachments.enabled(),"Photo evidence requires enabled attachments");
            policy.assignee(farm,row.assignedMembershipId());
            schedule(farm,row.scheduleId(),row.assignedMembershipId(),row.vaccineName());
            return repository.open(farm,session,guard.authorize(farm,true));
        });
    }
    private void schedule(UUID farm,UUID schedule,UUID assignee,String vaccine) {
        if(schedule==null)return;
        var row=operations.get(VACCINATION_SCHEDULE,farm,schedule,VaccinationSchedule.class);
        available(row.status()!=ScheduleStatus.CANCELLED,"Schedule is cancelled");
        valid(Objects.equals(row.assignedMembershipId(),assignee),"Session assignee must match schedule");
        valid(row.vaccineName().equals(vaccine),"Session vaccine must match schedule");
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void checkRecord(UUID farm,RecordRequest request) {
        if(request.executionSessionId()==null)return;
        var row=repository.get(farm,request.executionSessionId(),true);
        available(row.status()!=SessionStatus.DRAFT,"Session has not been opened");
        policy.executor(row.assignedMembershipId());
        valid(Objects.equals(row.scheduleId(),request.scheduleId()),"Record must match execution schedule");
        valid(row.vaccineName().equals(request.vaccineName().trim()),"Record vaccine must match execution session");
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void recordCreated(UUID farm,UUID actor,UUID record,UUID session) {
        if(session==null)return;
        var row=repository.get(farm,session,true);
        var actual=operations.get(VACCINATION_RECORD,farm,record,VaccinationRecord.class);
        available(row.status()!=SessionStatus.DRAFT,"Session has not been opened");
        policy.executor(row.assignedMembershipId());
        valid(Objects.equals(actual.executionSessionId(),session)&&Objects.equals(actual.scheduleId(),row.scheduleId())
                &&row.vaccineName().equals(actual.vaccineName())&&actor.equals(actual.createdBy()),"Actual record must match session");
        repository.link(farm,row,actor,record);
    }
    @Transactional(readOnly=true) public SessionView get(UUID farm,UUID session) {
        guard.authorize(farm,false);
        var row=repository.get(farm,session,false);
        access.require(row);
        return row;
    }
    @Transactional(readOnly=true) public PageResponse<SessionView> list(UUID farm,int page,int size) {
        access.requireMember(farm);
        var result=repository.list(farm,tenant.getMembershipId(),access.owner(),page,size);
        result.items().forEach(access::require);
        return result;
    }
}
