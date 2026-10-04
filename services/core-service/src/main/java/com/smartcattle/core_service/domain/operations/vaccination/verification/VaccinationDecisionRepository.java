package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Review;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReviewOutcome;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReviewView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.CohortRecordView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReviewerView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Repository
@RequiredArgsConstructor
public class VaccinationDecisionRepository {
    private final JdbcTemplate jdbc;
    private final VaccinationExecutionRepository sessions;
    record ReviewRecord(UUID id,UUID cattle,UUID performer,boolean required,long inputVersion,String outcome) {}
    public Long cohort(UUID farm,UUID session) {
        return jdbc.queryForObject("SELECT max(cohort_version) FROM vaccination_review_cohorts WHERE farm_id=? AND session_id=?",Long.class,farm,session);
    }
    public List<ReviewRecord> records(UUID farm,UUID session) {
        return jdbc.query("""
                SELECT c.*,d.outcome FROM vaccination_review_cohort_records c
                 LEFT JOIN LATERAL(SELECT r.outcome FROM vaccination_review_decisions r WHERE r.farm_id=c.farm_id AND r.session_id=c.session_id
                  AND r.record_id=c.record_id AND r.review_input_version=c.review_input_version ORDER BY r.session_version DESC LIMIT 1) d ON true
                WHERE c.farm_id=? AND c.session_id=? AND c.cohort_version=(SELECT max(cohort_version) FROM vaccination_review_cohorts WHERE farm_id=? AND session_id=?)
                ORDER BY c.record_id
                """,(r,n)->new ReviewRecord(r.getObject("record_id",UUID.class),r.getObject("cattle_id",UUID.class),r.getObject("performed_by",UUID.class),
                r.getBoolean("review_required"),r.getLong("review_input_version"),r.getString("outcome")),farm,session,farm,session);
    }
    public void designate(UUID farm,SessionView session,UUID membership,UUID actor,String reason) {
        boolean active=Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN users u ON u.id=m.user_id WHERE m.farm_id=? AND m.id=?
                 AND m.status='ACTIVE' AND u.enabled=true AND u.email_verified=true AND u.platform_role IS NULL)
                """,Boolean.class,farm,membership));
        if(!active)throw new OperationsNotFoundException();
        jdbc.update("""
                INSERT INTO vaccination_session_reviewers(farm_id,session_id,membership_id,designated_by) VALUES (?,?,?,?)
                ON CONFLICT(session_id) DO UPDATE SET membership_id=excluded.membership_id,designated_by=excluded.designated_by,designated_at=clock_timestamp()
                 WHERE vaccination_session_reviewers.farm_id=excluded.farm_id
                """,farm,session.id(),membership,actor);
        jdbc.update("INSERT INTO vaccination_reviewer_events(id,farm_id,session_id,membership_id,actor_id,session_version,reason) VALUES (?,?,?,?,?,?,?)",
                UUID.randomUUID(),farm,session.id(),membership,actor,session.version()+1,reason);
    }
    public void review(UUID farm,SessionView session,UUID actor,Review request,ReviewRecord record) {
        jdbc.update("""
                INSERT INTO vaccination_review_decisions(id,farm_id,session_id,cohort_version,record_id,review_input_version,session_version,
                 reviewer_id,outcome,observed_at,method,note) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,UUID.randomUUID(),farm,session.id(),cohort(farm,session.id()),record.id(),record.inputVersion(),session.version()+1,
                actor,request.outcome().name(),request.observedAt(),request.method(),request.note());
    }
    public void resolution(UUID farm,SessionView session,UUID actor,String kind,String reason) {
        jdbc.update("INSERT INTO vaccination_session_resolutions(id,farm_id,session_id,session_version,cohort_version,kind,actor_id,reason) VALUES (?,?,?,?,?,?,?,?)",
                UUID.randomUUID(),farm,session.id(),session.version()+1,cohort(farm,session.id()),kind,actor,reason);
    }
    public SessionView advance(UUID farm,SessionView session,UUID actor,SessionStatus status,String event,UUID record,String reason) {
        available(jdbc.update("UPDATE vaccination_execution_sessions SET status=?,version=version+1,updated_at=clock_timestamp() WHERE farm_id=? AND id=? AND version=?",
                status.name(),farm,session.id(),session.version())==1,"Session version changed");
        sessions.event(farm,session.id(),actor,session.version()+1,event,record,reason);
        return sessions.get(farm,session.id(),false);
    }
    public boolean materialsConfirmed(UUID farm,UUID session) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT NOT EXISTS(SELECT 1 FROM vaccine_material_movements m WHERE m.farm_id=? AND m.session_id=?
                 AND NOT EXISTS(SELECT 1 FROM vaccine_material_confirmations c WHERE c.farm_id=m.farm_id AND c.session_id=m.session_id
                  AND c.movement_id=m.id AND c.actor_id<>m.actor_id))
                """,Boolean.class,farm,session));
    }
    public PageResponse<ReviewView> history(UUID farm,UUID session,int page,int size) {
        PageResponse.validate(page,size);
        long count=jdbc.queryForObject("SELECT count(*) FROM vaccination_review_decisions WHERE farm_id=? AND session_id=?",Long.class,farm,session);
        return PageResponse.of(jdbc.query("SELECT * FROM vaccination_review_decisions WHERE farm_id=? AND session_id=? ORDER BY session_version DESC LIMIT ? OFFSET ?",
                (r,n)->new ReviewView(r.getObject("id",UUID.class),r.getObject("record_id",UUID.class),r.getLong("cohort_version"),r.getLong("session_version"),
                        r.getObject("reviewer_id",UUID.class),ReviewOutcome.valueOf(r.getString("outcome")),r.getObject("observed_at",LocalDateTime.class),
                        r.getString("method"),r.getString("note"),r.getTimestamp("recorded_at").toInstant()),farm,session,size,(long)page*size),page,size,count);
    }
    public ReviewerView reviewer(UUID farm,UUID session) {
        return jdbc.query("""
                SELECT r.*,m.user_id,(m.status='ACTIVE' AND u.enabled AND u.email_verified AND u.platform_role IS NULL) AS active
                FROM vaccination_session_reviewers r JOIN farm_memberships m ON m.farm_id=r.farm_id AND m.id=r.membership_id
                 JOIN users u ON u.id=m.user_id WHERE r.farm_id=? AND r.session_id=?
                """,(r,n)->new ReviewerView(r.getObject("membership_id",UUID.class),r.getObject("user_id",UUID.class),r.getObject("designated_by",UUID.class),
                        r.getTimestamp("designated_at").toInstant(),r.getBoolean("active")),farm,session).stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    public PageResponse<CohortRecordView> cohortRecords(UUID farm,UUID session,UUID actor,boolean owner,int page,int size) {
        PageResponse.validate(page,size);Long current=cohort(farm,session);
        if(current==null)return PageResponse.of(List.of(),page,size,0);
        String where=" WHERE c.farm_id=? AND c.session_id=? AND c.cohort_version=? AND (? OR (c.review_required=true AND c.performed_by<>?))";
        long count=jdbc.queryForObject("SELECT count(*) FROM vaccination_review_cohort_records c"+where,Long.class,farm,session,current,owner,actor);
        var rows=jdbc.query("""
                SELECT c.*,d.outcome,EXISTS(SELECT 1 FROM vaccination_review_samples s WHERE s.farm_id=c.farm_id
                 AND s.session_id=c.session_id AND s.record_id=c.record_id) AS sampled FROM vaccination_review_cohort_records c
                LEFT JOIN LATERAL(SELECT r.outcome FROM vaccination_review_decisions r WHERE r.farm_id=c.farm_id AND r.session_id=c.session_id
                 AND r.record_id=c.record_id AND r.review_input_version=c.review_input_version ORDER BY r.session_version DESC LIMIT 1) d ON true
                """+where+" ORDER BY c.record_id LIMIT ? OFFSET ?",(r,n)->new CohortRecordView(r.getObject("record_id",UUID.class),r.getObject("cattle_id",UUID.class),
                        r.getObject("performed_by",UUID.class),r.getBoolean("review_required"),r.getBoolean("sampled"),r.getLong("review_input_version"),
                        r.getString("outcome")==null?null:ReviewOutcome.valueOf(r.getString("outcome"))),farm,session,current,owner,actor,size,(long)page*size);
        return PageResponse.of(rows,page,size,count);
    }
}
