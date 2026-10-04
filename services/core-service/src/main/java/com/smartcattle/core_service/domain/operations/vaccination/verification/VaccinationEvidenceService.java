package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.AttachmentBindingService;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.AccessChannel;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.BindingTarget;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Caller;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Purpose;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos.Declare;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos.EvidenceView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos.Kind;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class VaccinationEvidenceService {
    private final CattleCommandGuard guard;
    private final VaccinationExecutionRepository sessions;
    private final VaccinationSessionAccess access;
    private final VaccinationEvidenceRepository evidence;
    private final AttachmentBindingService bindings;
    private final JdbcTemplate jdbc;
    @Transactional public EvidenceView declare(UUID farm,UUID session,String key,Declare request) {
        // Live session ACL also precedes a stored reply; revocation cannot replay private proof.
        guard.lock(farm,false);var authorized=sessions.get(farm,session,true);UUID actor=access.require(authorized);
        if(request.kind()==Kind.REVIEW_OBSERVATION) {
            if(!access.reviewer(farm,session,actor))throw new AppException(ErrorCode.FORBIDDEN);
            valid(access.independent(farm,request.recordId(),actor),"Review observations require an independent designated reviewer");
        }else access.requirePerformer(authorized);
        return guard.execute(farm,false,"POST","/vaccination-execution-sessions/"+session+"/evidence",key,request,EvidenceView.class,()->{
            var row=sessions.get(farm,session,true);
            available(row.version()==request.expectedVersion(),"Session version changed");
            available(row.status()!=SessionStatus.DRAFT && row.status()!=SessionStatus.ACCEPTED && row.status()!=SessionStatus.CANCELLED,"Session does not accept new evidence");
            valid(request.kind()!=null && request.captureSource()!=null,"Evidence kind and source are required");
            valid(request.clientCaptureId()!=null && !request.clientCaptureId().isBlank() && request.clientCaptureId().length()<=128,"Capture ID is required");
            valid(request.note()==null || request.note().length()<=2000,"Note is too long");
            boolean recordEvidence=request.kind()==Kind.CATTLE_IDENTIFICATION || request.kind()==Kind.REVIEW_OBSERVATION;
            valid(recordEvidence==(request.recordId()!=null),"Evidence record scope does not match its kind");
            if(request.recordId()!=null && !Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM vaccination_execution_record_links WHERE farm_id=? AND session_id=? AND record_id=?)",
                    Boolean.class,farm,session,request.recordId()))) throw new OperationsNotFoundException();
            if(request.kind()==Kind.REVIEW_OBSERVATION) {
                valid(access.reviewer(farm,session,actor) && access.independent(farm,request.recordId(),actor),"Review observations require an independent designated reviewer");
            } else valid(access.performer(row),"Only the session owner or assignee may declare performed evidence");
            boolean gps=request.latitude()!=null || request.longitude()!=null || request.accuracyMeters()!=null;
            valid(!gps || (finite(request.latitude(),-90,90) && finite(request.longitude(),-180,180)
                    && (request.accuracyMeters()==null || finite(request.accuracyMeters(),0,Double.MAX_VALUE))),"Invalid location claim");
            available(!evidence.captureExists(farm,session,actor,request.clientCaptureId()),"Capture ID was already used");
            UUID id=evidence.insert(farm,session,actor,row.version()+1,request);
            bindings.bind(new Caller(actor,farm,AccessChannel.TENANT),new BindingTarget(farm,Purpose.VACCINATION_EVIDENCE,session,id),request.attachmentIds());
            jdbc.update("UPDATE vaccination_execution_sessions SET version=version+1,updated_at=clock_timestamp() WHERE farm_id=? AND id=?",farm,session);
            sessions.event(farm,session,actor,row.version()+1,"EVIDENCE",request.recordId(),null);
            return evidence.get(farm,session,id);
        });
    }
    @Transactional(readOnly=true) public PageResponse<EvidenceView> list(UUID farm,UUID session,int page,int size) {
        guard.authorize(farm,false); UUID actor=access.require(sessions.get(farm,session,false));
        return evidence.list(farm,session,actor,access.owner(),access.reviewer(farm,session,actor),page,size);
    }
    private static boolean finite(Double value,double min,double max) {return value!=null && Double.isFinite(value) && value>=min && value<=max;}
}
