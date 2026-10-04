package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.CreateSession;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.EvidenceMode;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Policy;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class VaccinationExecutionRepository {
    private final JdbcTemplate jdbc;
    public SessionView get(UUID farm, UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM vaccination_execution_sessions WHERE farm_id=? AND id=?"+(lock?" FOR UPDATE":""),
                (row,index)->view(row),farm,id).stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    public SessionView insert(UUID farm, UUID actor, CreateSession request, Policy policy) {
        UUID id=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vaccination_execution_sessions(id,farm_id,schedule_id,assigned_membership_id,product_code,
                vaccine_name,dose_definition,evidence_mode,sample_percent,created_by) VALUES (?,?,?,?,?,?,?,?,?,?)
                """,id,farm,request.scheduleId(),request.assignedMembershipId(),request.productCode().trim(),
                request.vaccineName().trim(),request.doseDefinition().trim(),policy.mode().name(),policy.samplePercent(),actor);
        event(farm,id,actor,1,"CREATE",null,null);
        return get(farm,id,false);
    }
    public SessionView open(UUID farm, UUID id, UUID actor) {
        jdbc.update("UPDATE vaccination_execution_sessions SET status='OPEN',version=version+1,opened_at=clock_timestamp(),updated_at=clock_timestamp() WHERE farm_id=? AND id=?",farm,id);
        var row=get(farm,id,false);
        event(farm,id,actor,row.version(),"OPEN",null,null);
        return row;
    }
    public void link(UUID farm, SessionView session, UUID actor, UUID record) {
        String kind=session.status()==SessionStatus.OPEN?"CURRENT":"LATE";
        jdbc.update("INSERT INTO vaccination_execution_record_links(farm_id,session_id,record_id,association_kind) VALUES (?,?,?,?)",farm,session.id(),record,kind);
        jdbc.update("UPDATE vaccination_execution_sessions SET version=version+1,updated_at=clock_timestamp() WHERE farm_id=? AND id=?",farm,session.id());
        event(farm,session.id(),actor,session.version()+1,"RECORD_"+kind,record,null);
    }
    public void event(UUID farm, UUID session, UUID actor, long version, String kind, UUID record, String reason) {
        jdbc.update("INSERT INTO vaccination_execution_events(id,farm_id,session_id,actor_id,session_version,event_type,record_id,reason) VALUES (?,?,?,?,?,?,?,?)",
                UUID.randomUUID(),farm,session,actor,version,kind,record,reason);
    }
    public PageResponse<SessionView> list(UUID farm, UUID assignee, boolean owner, int page, int size) {
        PageResponse.validate(page,size);
        String where=" WHERE farm_id=?"+(owner?"":" AND (assigned_membership_id=? OR id IN (SELECT session_id FROM vaccination_session_reviewers WHERE farm_id=? AND membership_id=?))");
        var args=new ArrayList<Object>();args.add(farm);if(!owner){args.add(assignee);args.add(farm);args.add(assignee);}
        long total=jdbc.queryForObject("SELECT count(*) FROM vaccination_execution_sessions"+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        return PageResponse.of(jdbc.query("SELECT * FROM vaccination_execution_sessions"+where+" ORDER BY created_at,id LIMIT ? OFFSET ?",
                (row,index)->view(row),args.toArray()),page,size,total);
    }
    private static SessionView view(ResultSet row) throws SQLException {
        return new SessionView(row.getObject("id",UUID.class),row.getObject("farm_id",UUID.class),row.getObject("schedule_id",UUID.class),
                row.getObject("assigned_membership_id",UUID.class),row.getString("product_code"),row.getString("vaccine_name"),row.getString("dose_definition"),
                new Policy(EvidenceMode.valueOf(row.getString("evidence_mode")),row.getInt("sample_percent")),SessionStatus.valueOf(row.getString("status")),
                row.getLong("version"),row.getObject("created_by",UUID.class),time(row,"created_at"),time(row,"updated_at"),time(row,"opened_at"));
    }
    private static Instant time(ResultSet row,String column) throws SQLException {
        var value=row.getTimestamp(column);return value==null?null:value.toInstant();
    }
}
