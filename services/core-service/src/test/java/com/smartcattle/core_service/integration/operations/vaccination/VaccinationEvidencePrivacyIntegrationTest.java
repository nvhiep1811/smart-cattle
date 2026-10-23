package com.smartcattle.core_service.integration.operations.vaccination;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationExecutionRepository;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationSessionAccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class VaccinationEvidencePrivacyIntegrationTest extends VaccinationEvidenceFixture {
    @Autowired VaccinationSessionAccess access;
    @Autowired VaccinationExecutionRepository sessions;
    @Autowired FarmCommandGuard guard;
    @Autowired UserRepository users;
    @Test void cachedOwnerRoleCannotOutliveCurrentMembershipRole() throws Exception {
        var owner=owner();UUID session=opened(owner,null);
        var attributes=new ServletRequestAttributes(new MockHttpServletRequest());RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(users.findById(owner.user()).orElseThrow(),null,List.of()));
        try {
            new TransactionTemplate(transactions).executeWithoutResult(tx->{
                guard.authorize(owner.farm(),false); // Populate the same request/JPA membership snapshot used before lock contention.
                jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",owner.farm(),owner.user());
                assertThatThrownBy(()->access.require(sessions.get(owner.farm(),session,false))).isInstanceOf(OperationsNotFoundException.class);
            });
        } finally {SecurityContextHolder.clearContext();attributes.requestCompleted();RequestContextHolder.resetRequestAttributes();}
    }
    @Test void platformAdminCannotUseTenantEvidenceRouteDespiteLegacyFarmMembership() throws Exception {
        var owner=owner();UUID session=opened(owner,null);UUID file=upload(owner,session,true);
        write(owner,path(session,"evidence"),evidence(owner,session,file,"VIAL_LABEL_BEFORE"),201);
        jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?",owner.user());
        assertThat(mvc.perform(as(get(path(session,"evidence")),owner)).andReturn().getResponse().getStatus()).isIn(403,404);
    }
    @Test void workerSeesOwnProofButNotOtherUploadersOrPrivateSessionList() throws Exception {
        var owner=owner(); var worker=worker(owner); UUID session=opened(owner,worker);
        UUID ownerFile=upload(owner,session,true);
        write(owner,path(session,"evidence"),evidence(owner,session,ownerFile,"VIAL_LABEL_BEFORE"),201);
        call(as(get("/attachments/"+ownerFile),worker),null,404);
        UUID workerFile=upload(worker,session,true);
        write(worker,path(session,"evidence"),evidence(worker,session,workerFile,"VIAL_LABEL_AFTER"),201);
        assertThat(read(worker,"/attachments/"+workerFile).path("state").asText()).isEqualTo("BOUND");
        assertThat(read(worker,path(session,"evidence")).path("page").path("totalElements").asLong()).isEqualTo(1);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",owner.farm(),worker.user());
        call(as(get("/attachments/"+workerFile),worker),null,403);
    }
    @Test void gpsClaimsStayOutOfAuditAndInvalidPairsAreRejected() throws Exception {
        var owner=owner(); UUID session=opened(owner,null); UUID file=upload(owner,session,true);
        var body=new HashMap<>(evidence(owner,session,file,"VIAL_LABEL_BEFORE"));
        body.put("latitude",10.123456); write(owner,path(session,"evidence"),body,400);
        body.put("longitude",106.654321); body.put("accuracyMeters",3.5);
        var result=write(owner,path(session,"evidence"),body,201);
        assertThat(result.path("latitude").asDouble()).isEqualTo(10.123456);
        assertThat(jdbc.queryForObject("SELECT coalesce(string_agg(reason,' '),'') FROM vaccination_execution_events WHERE session_id=?",String.class,session))
                .doesNotContain("10.123456","106.654321");
        var foreign=owner(); call(as(get(path(session,"evidence")),foreign),null,404);
        jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?",foreign.user());
        call(as(get("/admin/attachments/"+file),foreign),null,403);
    }
    @Test void reviewerReadRequiresCurrentDesignationAndIndependentRecord() throws Exception {
        var owner=owner(); var reviewer=worker(owner); var other=worker(owner);
        UUID session=opened(owner,null); UUID record=record(owner,session); UUID file=upload(owner,session,true);
        var body=new HashMap<>(evidence(owner,session,file,"CATTLE_IDENTIFICATION")); body.put("recordId",record);
        write(owner,path(session,"evidence"),body,201);
        call(as(get("/attachments/"+file),reviewer),null,404);
        jdbc.update("INSERT INTO vaccination_session_reviewers(farm_id,session_id,membership_id,designated_by) VALUES (?,?,?,?)",
                owner.farm(),session,membership(reviewer),owner.user());
        assertThat(read(reviewer,"/attachments/"+file).path("state").asText()).isEqualTo("BOUND");
        call(as(get("/attachments/"+file),other),null,404);
        jdbc.update("UPDATE vaccination_session_reviewers SET membership_id=? WHERE session_id=?",membership(other),session);
        call(as(get("/attachments/"+file),reviewer),null,404);
    }
    @Test void workerActualRecordSurvivesMissingEvidence() throws Exception {
        var owner=owner(); var worker=worker(owner); var request=session(null,membership(worker));
        request.put("policy",Map.of("mode","DUAL_CONFIRMATION","samplePercent",10));
        UUID session=UUID.fromString(open(owner,write(owner,"/vaccination-execution-sessions",request,201)).path("id").asText());
        var actual=actual(cattle(owner)); actual.put("executionSessionId",session);
        assertThat(write(worker,"/vaccination-records",actual,201).path("id").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_evidence WHERE session_id=?",Long.class,session)).isZero();
    }
    @Test void designatedPerformerCannotReviewOrReadAnotherUploaderProofOfOwnRecord() throws Exception {
        var owner=owner(); var worker=worker(owner); UUID session=opened(owner,worker);
        var actual=actual(cattle(owner)); actual.put("executionSessionId",session);
        UUID record=UUID.fromString(write(worker,"/vaccination-records",actual,201).path("id").asText());
        UUID file=upload(owner,session,true); var body=new HashMap<>(evidence(owner,session,file,"CATTLE_IDENTIFICATION"));body.put("recordId",record);
        write(owner,path(session,"evidence"),body,201);
        jdbc.update("INSERT INTO vaccination_session_reviewers(farm_id,session_id,membership_id,designated_by) VALUES (?,?,?,?)",
                owner.farm(),session,membership(worker),owner.user());
        call(as(get("/attachments/"+file),worker),null,404);
        var observation=new HashMap<>(evidence(worker,session,upload(worker,session,true),"REVIEW_OBSERVATION")); observation.put("recordId",record);
        write(worker,path(session,"evidence"),observation,400);
        assertThat(read(worker,path(session,"evidence")).path("page").path("totalElements").asLong()).isZero();
    }
}
