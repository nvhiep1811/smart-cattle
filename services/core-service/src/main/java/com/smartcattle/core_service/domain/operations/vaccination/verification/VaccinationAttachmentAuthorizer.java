package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentPurposeHandler;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Component
@RequiredArgsConstructor
public class VaccinationAttachmentAuthorizer implements AttachmentPurposeHandler {
    private final VaccinationExecutionRepository sessions;
    private final VaccinationSessionAccess access;
    private final JdbcTemplate jdbc;
    @Override public Purpose purpose() {return Purpose.VACCINATION_EVIDENCE;}
    @Override public UUID farm(UUID parent) {
        return jdbc.query("SELECT farm_id FROM vaccination_execution_sessions WHERE id=?",(r,n)->r.getObject(1,UUID.class),parent)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    @Override public void authorizeParent(Caller caller,Scope scope,boolean write) {
        if(caller.channel()!=AccessChannel.TENANT || !scope.farmId().equals(caller.farmId())) throw new OperationsNotFoundException();
        var row=sessions.get(scope.farmId(),scope.parentId(),write);
        if(!access.require(row).equals(caller.userId())) throw new OperationsNotFoundException();
        if(write) available(row.status()!=SessionStatus.DRAFT && row.status()!=SessionStatus.ACCEPTED && row.status()!=SessionStatus.CANCELLED,"Session does not accept new evidence");
    }
    @Override public void authorizeBinding(Caller caller,BindingTarget target) {
        boolean own=Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM vaccination_evidence WHERE farm_id=? AND session_id=? AND id=? AND uploader_id=?)",
                Boolean.class,target.farmId(),target.parentId(),target.resourceId(),caller.userId()));
        if(!own) throw new OperationsNotFoundException();
    }
    @Override public List<UUID> boundIds(BindingTarget target) {
        return jdbc.query("SELECT attachment_id FROM vaccination_evidence_attachment_links WHERE farm_id=? AND session_id=? AND evidence_id=? ORDER BY position",
                (r,n)->r.getObject(1,UUID.class),target.farmId(),target.parentId(),target.resourceId());
    }
    @Override public void link(Caller caller,BindingTarget target,List<UUID> ids) {
        authorizeBinding(caller,target);
        for(int position=0;position<ids.size();position++) jdbc.update("INSERT INTO vaccination_evidence_attachment_links(attachment_id,farm_id,purpose,session_id,evidence_id,position) VALUES (?,?, 'VACCINATION_EVIDENCE',?,?,?)",
                ids.get(position),target.farmId(),target.parentId(),target.resourceId(),position);
    }
    @Override public void authorizeBound(Caller caller,Scope scope,UUID attachment) {
        authorizeParent(caller,scope,false);
        var rows=jdbc.query("SELECT e.uploader_id,e.record_id FROM vaccination_evidence_attachment_links l JOIN vaccination_evidence e ON e.id=l.evidence_id AND e.farm_id=l.farm_id AND e.session_id=l.session_id"
                +" WHERE l.attachment_id=? AND l.farm_id=? AND l.session_id=?",(r,n)->new UUID[]{r.getObject(1,UUID.class),r.getObject(2,UUID.class)},attachment,scope.farmId(),scope.parentId());
        if(rows.size()!=1) throw new OperationsNotFoundException();
        var row=rows.getFirst();
        if(!access.owner() && !row[0].equals(caller.userId()) && !(access.reviewer(scope.farmId(),scope.parentId(),caller.userId())
                && (row[1]==null || access.independent(scope.farmId(),row[1],caller.userId())))) throw new OperationsNotFoundException();
    }
}
