package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.integration.operations.vaccination.VaccinationVerificationFixture.Actor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class VaccinationEvidenceReviewIntegrationTest extends VaccinationEvidenceFixture {
    @Test void dualConfirmationRequiresEachIndependentRecord() throws Exception {
        Actor owner=owner(),reviewer=worker(owner);UUID session=openedPhoto(owner,"DUAL_CONFIRMATION"),lot=lot(owner,"DOSE");
        move(owner,session,lot,"ISSUE","2");UUID first=record(owner,session),second=record(owner,session);
        allocate(owner,session,first,lot,"1");allocate(owner,session,second,lot,"1");vials(owner,session);cattlePhoto(owner,session,first);cattlePhoto(owner,session,second);
        designate(owner,session,reviewer);submit(owner,session);confirm(owner,reviewer,session);
        review(owner,reviewer,session,first);accept(owner,session,409);review(owner,reviewer,session,second);accept(owner,session,200);
        assertThat(verification(owner,first).path("status").asText()).isEqualTo("VERIFIED");
        assertThat(verification(owner,second).path("status").asText()).isEqualTo("VERIFIED");
    }
    @Test void photoAcceptanceChecksLateRecordsAddedByAmendment() throws Exception {
        Actor owner=owner(),reviewer=worker(owner);UUID session=openedPhoto(owner,"PHOTO"),lot=lot(owner,"DOSE");
        move(owner,session,lot,"ISSUE","1");UUID first=record(owner,session);allocate(owner,session,first,lot,"1");
        vials(owner,session);cattlePhoto(owner,session,first);designate(owner,session,reviewer);submit(owner,session);confirm(owner,reviewer,session);
        review(owner,reviewer,session,first);accept(owner,session,200);
        UUID late=record(owner,session);long version=version(owner,session);
        write(owner,path(session,"amendments"),Map.of("expectedVersion",version,"reason","Delayed actual",
                "lateRecordIds",List.of(late),"allocationChanges",List.of(allocation(late,lot,"1",version)),"extendedReviewRecordIds",List.of(),
                "movementChanges",List.of(movement(lot,"ISSUE","1",version))),200);
        review(owner,reviewer,session,late);confirm(owner,reviewer,session);accept(owner,session,409);
        cattlePhoto(owner,session,late);accept(owner,session,200);
    }
    private UUID openedPhoto(Actor owner,String mode) throws Exception {
        var body=session(null,null);body.put("policy",Map.of("mode",mode,"samplePercent",10));
        return UUID.fromString(open(owner,write(owner,"/vaccination-execution-sessions",body,201)).path("id").asText());
    }
    private void vials(Actor owner,UUID session) throws Exception {
        for(String kind:List.of("VIAL_LABEL_BEFORE","VIAL_LABEL_AFTER"))write(owner,path(session,"evidence"),evidence(owner,session,upload(owner,session,true),kind),201);
    }
    private void cattlePhoto(Actor owner,UUID session,UUID record) throws Exception {
        var body=new HashMap<String,Object>(evidence(owner,session,upload(owner,session,true),"CATTLE_IDENTIFICATION"));body.put("recordId",record);
        write(owner,path(session,"evidence"),body,201);
    }
    private void designate(Actor owner,UUID session,Actor reviewer) throws Exception {
        write(owner,path(session,"reviewers"),Map.of("membershipId",membership(reviewer),"expectedVersion",version(owner,session),"reason","Independent"),200);
    }
    private void submit(Actor owner,UUID session) throws Exception {write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),200);}
    private void confirm(Actor owner,Actor reviewer,UUID session) throws Exception {
        write(reviewer,path(session,"movements/"+lastMovement(session)+"/confirm"),Map.of("expectedVersion",version(owner,session),"reason","Independently counted"),200);
    }
    private void review(Actor owner,Actor reviewer,UUID session,UUID record) throws Exception {
        write(reviewer,path(session,"reviews"),Map.of("recordId",record,"outcome","CONFIRMED","observedAt","2026-10-01T11:00:00",
                "method","ON_SITE","note","Independent visit","expectedVersion",version(owner,session)),200);
    }
    private void accept(Actor owner,UUID session,int code) throws Exception {
        write(owner,path(session,"resolutions"),Map.of("expectedVersion",version(owner,session),"kind","ACCEPT","reason","Reviewed"),code);
    }
}
