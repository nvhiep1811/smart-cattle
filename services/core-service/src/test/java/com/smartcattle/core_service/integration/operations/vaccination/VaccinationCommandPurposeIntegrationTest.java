package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.integration.operations.vaccination.VaccinationVerificationFixture.Actor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class VaccinationCommandPurposeIntegrationTest extends VaccinationEvidenceFixture {
    private int replayStatus(Actor actor,String path,UUID key,Object body) throws Exception {
        return mvc.perform(as(post(path),actor).header("Idempotency-Key",key).contentType("application/json")
                .content(json.writeValueAsString(body))).andReturn().getResponse().getStatus();
    }

    @Test void residualOwnerMembershipCannotCreateOpenSubmitOrReplayAsPlatformAdmin() throws Exception {
        var owner=owner(); var createBody=session(null,null); UUID createKey=UUID.randomUUID();
        var created=call(as(post("/vaccination-execution-sessions"),owner).header("Idempotency-Key",createKey),createBody,201);
        UUID session=UUID.fromString(created.path("id").asText()); UUID openKey=UUID.randomUUID();
        var openBody=Map.of("expectedVersion",created.path("version").asLong());
        call(as(post(path(session,"open")),owner).header("Idempotency-Key",openKey),openBody,200);
        UUID lotKey=UUID.randomUUID();
        var lotBody=Map.of("productCode","VACCINE-A","lotNumber","LOT-"+UUID.randomUUID(),"expiryDate","2027-01-01","unit","DOSE","labelDoseReference","One defined dose");
        UUID lot=UUID.fromString(call(as(post("/vaccine-lots"),owner).header("Idempotency-Key",lotKey),lotBody,201).path("id").asText());
        move(owner,session,lot,"ISSUE","1");
        UUID record=record(owner,session);allocate(owner,session,record,lot,"1");
        UUID submitKey=UUID.randomUUID();var submitBody=Map.of("expectedVersion",version(owner,session));
        call(as(post(path(session,"submissions")),owner).header("Idempotency-Key",submitKey),submitBody,200);
        jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?",owner.user());
        var statuses=List.of(replayStatus(owner,"/vaccination-execution-sessions",createKey,createBody),
                replayStatus(owner,path(session,"open"),openKey,openBody),
                replayStatus(owner,path(session,"submissions"),submitKey,submitBody),
                replayStatus(owner,"/vaccination-execution-sessions",UUID.randomUUID(),createBody),
                replayStatus(owner,"/vaccine-lots",lotKey,lotBody),
                mvc.perform(as(get("/vaccine-lots"),owner)).andReturn().getResponse().getStatus());
        assertThat(statuses).allMatch(code->code==403||code==404);
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void movementAndAllocationReplayHonorCurrentEffectiveRoleAndAssignment(boolean staysAssignee) throws Exception {
        var owner=owner();
        var created=write(owner,"/vaccination-execution-sessions",session(null,staysAssignee?membership(owner):null),201);
        UUID session=UUID.fromString(open(owner,created).path("id").asText()); UUID lot=lot(owner,"DOSE");
        UUID issueKey=UUID.randomUUID();var issueBody=movement(lot,"ISSUE","2",version(owner,session));
        call(as(post(path(session,"movements")),owner).header("Idempotency-Key",issueKey),issueBody,200);
        UUID original=lastMovement(session);UUID record=record(owner,session);
        UUID allocationKey=UUID.randomUUID();var allocationBody=allocation(record,lot,"1",version(owner,session));
        call(as(post(path(session,"allocations")),owner).header("Idempotency-Key",allocationKey),allocationBody,200);
        UUID compensationKey=UUID.randomUUID();var compensationBody=movement(lot,"COMPENSATION","1",version(owner,session));
        compensationBody.put("compensatesId",original);
        call(as(post(path(session,"movements")),owner).header("Idempotency-Key",compensationKey),compensationBody,200);
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",owner.farm(),owner.user());
        var movementStatuses=List.of(replayStatus(owner,path(session,"movements"),issueKey,issueBody),
                replayStatus(owner,path(session,"movements"),compensationKey,compensationBody));
        int allocationStatus=replayStatus(owner,path(session,"allocations"),allocationKey,allocationBody);
        assertThat(movementStatuses).allMatch(code->code==403||code==404);
        if(staysAssignee)assertThat(allocationStatus).isEqualTo(200);
        else assertThat(allocationStatus).isIn(403,404);
    }

    @Test void replacedReviewerWhoRemainsAssigneeCannotReplayReviewObservation() throws Exception {
        var owner=owner();var previous=worker(owner);var replacement=worker(owner);
        UUID session=opened(owner,previous);UUID record=record(owner,session);
        write(owner,path(session,"reviewers"),Map.of("membershipId",membership(previous),"expectedVersion",version(owner,session),"reason","First reviewer"),200);
        var body=new HashMap<String,Object>(evidence(previous,session,upload(previous,session,true),"REVIEW_OBSERVATION"));body.put("recordId",record);
        UUID key=UUID.randomUUID();call(as(post(path(session,"evidence")),previous).header("Idempotency-Key",key),body,201);
        write(owner,path(session,"reviewers"),Map.of("membershipId",membership(replacement),"expectedVersion",version(owner,session),"reason","Replaced reviewer"),200);
        assertThat(replayStatus(previous,path(session,"evidence"),key,body)).isIn(403,404);
    }
}
