package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos.CaptureSource;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos.Declare;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos.EvidenceView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos.Kind;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class VaccinationEvidenceRepository {
    private final JdbcTemplate jdbc;
    public boolean linkedRecordExists(UUID farm,UUID session,UUID record) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM vaccination_execution_record_links WHERE farm_id=? AND session_id=? AND record_id=?)",
                Boolean.class,farm,session,record));
    }
    public void advanceSessionVersion(UUID farm,UUID session) {
        jdbc.update("UPDATE vaccination_execution_sessions SET version=version+1,updated_at=clock_timestamp() WHERE farm_id=? AND id=?",farm,session);
    }
    public UUID insert(UUID farm,UUID session,UUID actor,long version,Declare request) {
        UUID id=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vaccination_evidence(id,farm_id,session_id,record_id,kind,uploader_id,client_capture_id,capture_source,
                 claimed_captured_at,latitude,longitude,accuracy_meters,note,session_version) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,id,farm,session,request.recordId(),request.kind().name(),actor,request.clientCaptureId(),request.captureSource().name(),
                request.claimedCapturedAt(),request.latitude(),request.longitude(),request.accuracyMeters(),request.note(),version);
        return id;
    }
    public boolean captureExists(UUID farm,UUID session,UUID actor,String capture) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM vaccination_evidence WHERE farm_id=? AND session_id=? AND uploader_id=? AND client_capture_id=?)",
                Boolean.class,farm,session,actor,capture));
    }
    public EvidenceView get(UUID farm,UUID session,UUID id) {
        var row=jdbc.query("SELECT * FROM vaccination_evidence WHERE farm_id=? AND session_id=? AND id=?",(r,n)->row(r),farm,session,id)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
        return attach(farm,List.of(row)).getFirst();
    }
    public PageResponse<EvidenceView> list(UUID farm,UUID session,UUID actor,boolean owner,boolean reviewer,int page,int size) {
        PageResponse.validate(page,size);
        String where=" FROM vaccination_evidence e LEFT JOIN vaccination_records r ON r.farm_id=e.farm_id AND r.id=e.record_id"
                +" WHERE e.farm_id=? AND e.session_id=? AND (? OR e.uploader_id=? OR (? AND (e.record_id IS NULL OR r.created_by<>?)))";
        var args=new ArrayList<Object>(List.of(farm,session,owner,actor,reviewer,actor));
        long total=jdbc.queryForObject("SELECT count(*)"+where,Long.class,args.toArray());
        args.add(size); args.add((long)page*size);
        var rows=jdbc.query("SELECT e.*"+where+" ORDER BY e.server_received_at,e.id LIMIT ? OFFSET ?",(r,n)->row(r),args.toArray());
        return PageResponse.of(attach(farm,rows),page,size,total);
    }
    private List<EvidenceView> attach(UUID farm,List<EvidenceView> rows) {
        if(rows.isEmpty())return List.of();
        var args=new ArrayList<Object>();args.add(farm);rows.forEach(row->args.add(row.id()));
        String in=String.join(",",Collections.nCopies(rows.size(),"?"));
        Map<UUID,List<FileSummary>> files=new LinkedHashMap<>();
        jdbc.query("SELECT l.evidence_id,a.id,a.file_name,a.verified_media_type,a.actual_bytes FROM vaccination_evidence_attachment_links l JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id"
                +" WHERE l.farm_id=? AND l.evidence_id IN ("+in+") ORDER BY l.evidence_id,l.position",rs->{
            UUID id=rs.getObject("id",UUID.class);
            files.computeIfAbsent(rs.getObject("evidence_id",UUID.class),ignored->new ArrayList<>()).add(new FileSummary(id,rs.getString("file_name"),
                    rs.getString("verified_media_type"),rs.getLong("actual_bytes"),State.BOUND,"/api/v1/attachments/"+id+"/content"));
        },args.toArray());
        // Exact reuse warning is farm-local only and does not expose hashes or foreign identifiers.
        Map<UUID,Boolean> reused=new LinkedHashMap<>();
        jdbc.query("""
                SELECT DISTINCT l.evidence_id FROM vaccination_evidence_attachment_links l
                 JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id
                 JOIN attachments other ON other.farm_id=a.farm_id AND other.sha256=a.sha256 AND other.id<>a.id
                 JOIN vaccination_evidence_attachment_links ol ON ol.attachment_id=other.id AND ol.farm_id=other.farm_id
                """+" WHERE l.farm_id=? AND l.evidence_id IN ("+in+")",rs->{reused.put(rs.getObject(1,UUID.class),true);},args.toArray());
        return rows.stream().map(r->new EvidenceView(r.id(),r.sessionId(),r.recordId(),r.kind(),r.uploaderId(),r.clientCaptureId(),r.captureSource(),r.claimedCapturedAt(),
                r.serverReceivedAt(),r.latitude(),r.longitude(),r.accuracyMeters(),r.note(),r.sessionVersion(),List.copyOf(files.getOrDefault(r.id(),List.of())),reused.containsKey(r.id()))).toList();
    }
    public boolean photoComplete(UUID farm,UUID session) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM vaccination_evidence e JOIN vaccination_evidence_attachment_links l ON l.evidence_id=e.id
                   WHERE e.farm_id=? AND e.session_id=? AND e.record_id IS NULL AND e.kind='VIAL_LABEL_BEFORE')
                 AND EXISTS(SELECT 1 FROM vaccination_evidence e JOIN vaccination_evidence_attachment_links l ON l.evidence_id=e.id
                   WHERE e.farm_id=? AND e.session_id=? AND e.record_id IS NULL AND e.kind IN ('VIAL_LABEL_AFTER','EMPTY_VIAL'))
                 AND NOT EXISTS(SELECT 1 FROM vaccination_execution_record_links r WHERE r.farm_id=? AND r.session_id=?
                   AND (r.association_kind='CURRENT' OR EXISTS(SELECT 1 FROM vaccination_review_cohort_records c
                     WHERE c.farm_id=r.farm_id AND c.session_id=r.session_id AND c.record_id=r.record_id
                      AND c.cohort_version=(SELECT max(cohort_version) FROM vaccination_review_cohorts WHERE farm_id=r.farm_id AND session_id=r.session_id)))
                   AND NOT EXISTS(SELECT 1 FROM vaccination_evidence e JOIN vaccination_evidence_attachment_links l ON l.evidence_id=e.id
                     WHERE e.farm_id=r.farm_id AND e.session_id=r.session_id AND e.record_id=r.record_id AND e.kind='CATTLE_IDENTIFICATION'))
                """,Boolean.class,farm,session,farm,session,farm,session));
    }
    private static EvidenceView row(ResultSet r) throws SQLException {
        var captured=r.getTimestamp("claimed_captured_at");
        return new EvidenceView(r.getObject("id",UUID.class),r.getObject("session_id",UUID.class),r.getObject("record_id",UUID.class),Kind.valueOf(r.getString("kind")),
                r.getObject("uploader_id",UUID.class),r.getString("client_capture_id"),CaptureSource.valueOf(r.getString("capture_source")),captured==null?null:captured.toLocalDateTime(),
                r.getTimestamp("server_received_at").toInstant(),r.getObject("latitude",Double.class),r.getObject("longitude",Double.class),r.getObject("accuracy_meters",Double.class),
                r.getString("note"),r.getLong("session_version"),List.of(),false);
    }
}
