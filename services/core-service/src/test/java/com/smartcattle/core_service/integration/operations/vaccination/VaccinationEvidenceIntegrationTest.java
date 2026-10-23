package com.smartcattle.core_service.integration.operations.vaccination;

import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

class VaccinationEvidenceIntegrationTest extends VaccinationEvidenceFixture {
    @Test void vaccinationIntentHasItsOwnSessionScope() throws Exception {
        var owner = owner();
        UUID session = opened(owner, null);
        var intent = write(owner, "/attachments/uploads", Map.of("purpose", "VACCINATION_EVIDENCE",
                "parentId", session, "fileName", "label.png", "declaredMediaType", "image/png", "expectedBytes", 64), 201);
        assertThat(intent.path("state").asText()).isEqualTo("PENDING_UPLOAD");
        assertThat(jdbc.queryForObject("SELECT vaccination_session_id FROM attachments WHERE id=?", UUID.class,
                UUID.fromString(intent.path("id").asText()))).isEqualTo(session);
    }
    @Test void readyEvidenceIsImmutableAndReplayDoesNotBindAgain() throws Exception {
        var owner=owner(); UUID session=opened(owner,null); UUID file=upload(owner,session,true);
        var body=evidence(owner,session,file,"VIAL_LABEL_BEFORE"); String key=UUID.randomUUID().toString();
        String path=path(session,"evidence");
        var first=call(as(post(path),owner)
                .header("Idempotency-Key",key),body,201);
        var replay=call(as(post(path),owner)
                .header("Idempotency-Key",key),body,201);
        assertThat(replay).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_evidence_attachment_links WHERE attachment_id=?",Long.class,file)).isEqualTo(1);
        call(as(delete("/attachments/"+file),owner),null,403);
        write(owner,path,evidence(owner,session,file,"VIAL_LABEL_AFTER"),409);
    }
    @Test void unreadyForeignAndPdfFilesDoNotBecomeEvidence() throws Exception {
        var owner=owner(); UUID session=opened(owner,null); UUID file=upload(owner,session,false);
        write(owner,path(session,"evidence"),evidence(owner,session,file,"VIAL_LABEL_BEFORE"),409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_evidence WHERE session_id=?",Long.class,session)).isZero();
        var other=owner(); UUID otherSession=opened(other,null); UUID foreign=upload(other,otherSession,true);
        write(owner,path(session,"evidence"),evidence(owner,session,foreign,"VIAL_LABEL_BEFORE"),404);
        write(owner,"/attachments/uploads",Map.of("purpose","VACCINATION_EVIDENCE","parentId",session,
                "fileName","x.pdf","declaredMediaType","application/pdf","expectedBytes",32),400);
    }
    @Test void anotherSessionCannotReuseAnOtherwiseReadyFile() throws Exception {
        var owner=owner(); UUID first=opened(owner,null); UUID second=opened(owner,null);
        UUID file=upload(owner,first,true);
        write(owner,path(second,"evidence"),evidence(owner,second,file,"VIAL_LABEL_BEFORE"),404);
        assertThat(jdbc.queryForObject("SELECT state FROM attachments WHERE id=?",String.class,file)).isEqualTo("READY");
    }
    @Test void competingCommandsCannotBindOneFileTwice() throws Exception {
        var owner=owner(); UUID session=opened(owner,null); UUID file=upload(owner,session,true);
        var body=evidence(owner,session,file,"VIAL_LABEL_BEFORE");
        var start=new CountDownLatch(1); var executor=Executors.newFixedThreadPool(2);
        try {
            var first=executor.submit(()->{start.await();return mvc.perform(as(post(path(session,"evidence")),owner)
                    .header("Idempotency-Key",UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(body))).andReturn().getResponse().getStatus();});
            var second=executor.submit(()->{start.await();return mvc.perform(as(post(path(session,"evidence")),owner)
                    .header("Idempotency-Key",UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(body))).andReturn().getResponse().getStatus();});
            start.countDown(); assertThat(List.of(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(201,409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_evidence WHERE session_id=?",Long.class,session)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_evidence_attachment_links WHERE attachment_id=?",Long.class,file)).isEqualTo(1);
        } finally {start.countDown();executor.shutdownNow();assertThat(executor.awaitTermination(10,TimeUnit.SECONDS)).isTrue();}
    }
    @Test void readyChatAndSupportFilesCannotBeBoundAsVaccinationEvidence() throws Exception {
        var owner=owner();var worker=worker(owner);UUID session=opened(owner,null);
        UUID chat=UUID.fromString(write(owner,"/farm-chat/conversations",Map.of("conversationType","GROUP","title","Evidence scope fixture",
                "memberMembershipIds",List.of(membership(worker))),201).path("id").asText());
        UUID support=UUID.randomUUID();jdbc.update("INSERT INTO support_conversations(id,farm_id,opened_by) VALUES (?,?,?)",support,owner.farm(),owner.user());
        UUID chatFile=upload(owner,chat,"FARM_CHAT_MESSAGE",true);UUID supportFile=upload(owner,support,"SUPPORT_CONVERSATION_MESSAGE",true);
        for(UUID file:List.of(chatFile,supportFile)) write(owner,path(session,"evidence"),evidence(owner,session,file,"VIAL_LABEL_BEFORE"),404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_evidence WHERE session_id=?",Long.class,session)).isZero();
    }
    @Test void evidenceAndFileLinksCannotBeRewrittenInTheDatabase() throws Exception {
        var owner=owner();UUID session=opened(owner,null);UUID file=upload(owner,session,true);
        UUID evidence=UUID.fromString(write(owner,path(session,"evidence"),evidence(owner,session,file,"VIAL_LABEL_BEFORE"),201).path("id").asText());
        assertThatThrownBy(()->jdbc.update("UPDATE vaccination_evidence SET note='replacement' WHERE id=?",evidence)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("UPDATE vaccination_evidence_attachment_links SET position=1 WHERE attachment_id=?",file)).isInstanceOf(DataIntegrityViolationException.class);
    }
    @Test void duplicateHashWarnsOnlyWithinTheSameFarm() throws Exception {
        var owner=owner(); UUID session=opened(owner,null); UUID first=upload(owner,session,true);
        var result=write(owner,path(session,"evidence"),evidence(owner,session,first,"VIAL_LABEL_BEFORE"),201);
        assertThat(result.path("duplicateHashWarning").asBoolean()).isFalse();
        UUID second=upload(owner,session,true);
        assertThat(write(owner,path(session,"evidence"),evidence(owner,session,second,"VIAL_LABEL_AFTER"),201)
                .path("duplicateHashWarning").asBoolean()).isTrue();
        var other=owner(); UUID isolated=opened(other,null); UUID third=upload(other,isolated,true);
        assertThat(write(other,path(isolated,"evidence"),evidence(other,isolated,third,"VIAL_LABEL_BEFORE"),201)
                .path("duplicateHashWarning").asBoolean()).isFalse();
    }
    @Test void photoSubmissionRequiresBothVialAndEachCattleEvidence() throws Exception {
        var owner=owner(); var request=session(null,null);
        request.put("policy",Map.of("mode","PHOTO","samplePercent",10));
        UUID session=UUID.fromString(open(owner,write(owner,"/vaccination-execution-sessions",request,201)).path("id").asText());
        UUID lot=lot(owner,"DOSE"); move(owner,session,lot,"ISSUE","1");
        UUID record=record(owner,session); allocate(owner,session,record,lot,"1");
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),409);
        for(String kind:new String[]{"VIAL_LABEL_BEFORE","VIAL_LABEL_AFTER"}) {
            UUID file=upload(owner,session,true); write(owner,path(session,"evidence"),evidence(owner,session,file,kind),201);
        }
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),409);
        var cattleEvidence=new HashMap<>(evidence(owner,session,upload(owner,session,true),"CATTLE_IDENTIFICATION"));
        cattleEvidence.put("recordId",record); write(owner,path(session,"evidence"),cattleEvidence,201);
        assertThat(write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),200)
                .path("status").asText()).isEqualTo("SUBMITTED");
    }
}
