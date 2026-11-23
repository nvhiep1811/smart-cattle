package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.integration.operations.vaccination.VaccinationVerificationFixture.Actor;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

abstract class VaccinationReviewFixture extends VaccineLedgerFixture {
    record Prepared(Actor owner, Actor reviewer, UUID session, UUID lot, List<UUID> records) {}
    Prepared prepared(int count) throws Exception {
        Actor owner=owner(),reviewer=worker(owner);UUID session=opened(owner,null),lot=lot(owner,"DOSE");
        move(owner,session,lot,"ISSUE",Integer.toString(count));
        var records=new ArrayList<UUID>();
        for(int i=0;i<count;i++){UUID record=record(owner,session);records.add(record);allocate(owner,session,record,lot,"1");}
        designate(owner,session,reviewer);
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),200);
        return new Prepared(owner,reviewer,session,lot,records);
    }
    void designate(Actor owner,UUID session,Actor reviewer) throws Exception {
        write(owner,path(session,"reviewers"),Map.of("membershipId",membership(reviewer),"expectedVersion",version(owner,session),"reason","Independent visit"),200);
    }
    Map<String,Object> reviewBody(UUID record,String outcome,long version) {
        return Map.of("recordId",record,"outcome",outcome,"observedAt","2026-10-01T11:00:00","method","ON_SITE",
                "note","Independent observation","expectedVersion",version);
    }
    JsonNode review(Prepared p,UUID record,String outcome,int status) throws Exception {
        return write(p.reviewer(),path(p.session(),"reviews"),reviewBody(record,outcome,version(p.owner(),p.session())),status);
    }
    JsonNode resolve(Prepared p,String kind,int status) throws Exception {
        return write(p.owner(),path(p.session(),"resolutions"),Map.of("kind",kind,"expectedVersion",version(p.owner(),p.session()),"reason","Owner decision"),status);
    }
    void confirm(Prepared p) throws Exception {
        write(p.reviewer(),path(p.session(),"movements/"+lastMovement(p.session())+"/confirm"),
                Map.of("expectedVersion",version(p.owner(),p.session()),"reason","Stock counted independently"),200);
    }
}
