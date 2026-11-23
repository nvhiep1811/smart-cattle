package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.integration.operations.vaccination.VaccinationReviewFixture.Prepared;
import com.smartcattle.core_service.integration.operations.vaccination.VaccinationVerificationFixture.Actor;

import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class VaccinationReviewIntegrationTest extends VaccinationReviewFixture {
    @Test void disputePreservesTheClinicalRecordAndCompletedTarget() throws Exception {
        Actor owner=owner(),reviewer=worker(owner);UUID cattle=cattle(owner),schedule=schedule(owner,cattle,null);
        UUID session=UUID.fromString(open(owner,write(owner,"/vaccination-execution-sessions",session(schedule,null),201)).path("id").asText());
        UUID lot=lot(owner,"DOSE");move(owner,session,lot,"ISSUE","1");
        UUID target=UUID.fromString(read(owner,"/vaccination-schedules/"+schedule+"/targets").at("/items/0/id").asText());
        var body=actual(cattle);body.put("scheduleId",schedule);body.put("targetId",target);body.put("executionSessionId",session);
        UUID record=UUID.fromString(write(owner,"/vaccination-records",body,201).path("id").asText());allocate(owner,session,record,lot,"1");designate(owner,session,reviewer);
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),200);
        String snapshot=jdbc.queryForObject("SELECT to_jsonb(r)::text FROM vaccination_records r WHERE id=?",String.class,record);
        write(reviewer,path(session,"reviews"),reviewBody(record,"DISPUTED",version(owner,session)),200);
        assertThat(jdbc.queryForObject("SELECT to_jsonb(r)::text FROM vaccination_records r WHERE id=?",String.class,record)).isEqualTo(snapshot);
        assertThat(jdbc.queryForObject("SELECT status FROM vaccination_targets WHERE id=?",String.class,target)).isEqualTo("COMPLETED");
    }
    @Test void notificationFailureRollsBackReviewVersionAndReceipt() throws Exception {
        Prepared p=prepared(1);long version=version(p.owner(),p.session());String key=UUID.randomUUID().toString();
        long notices=jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?",Long.class,p.owner().farm());
        String constraint="v_review_"+UUID.randomUUID().toString().replace("-","");
        // A temporary constraint affects this synthetic farm only; removed even on assertion failure.
        jdbc.execute("ALTER TABLE notifications ADD CONSTRAINT "+constraint+" CHECK(farm_id<>'"+p.owner().farm()+"'::uuid) NOT VALID");
        try {
            call(as(post(path(p.session(),"reviews")),p.reviewer()).header("Idempotency-Key",key),reviewBody(p.records().getFirst(),"DISPUTED",version),409);
        } finally {jdbc.execute("ALTER TABLE notifications DROP CONSTRAINT "+constraint);}
        assertThat(version(p.owner(),p.session())).isEqualTo(version);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_decisions WHERE session_id=?",Long.class,p.session())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND command_key=?",Long.class,p.owner().farm(),key)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?",Long.class,p.owner().farm())).isEqualTo(notices);
    }
    @Test void platformRoleChangeCannotReplayOwnerPurposeCommands() throws Exception {
        Prepared p=prepared(1);review(p,p.records().getFirst(),"CONFIRMED",200);confirm(p);
        record Command(String route,String key,Map<String,Object> body) {}
        var commands=new ArrayList<Command>();
        commands.add(new Command("resolutions",UUID.randomUUID().toString(),Map.of("expectedVersion",version(p.owner(),p.session()),"kind","ACCEPT","reason","Confirm")));
        var accept=commands.getFirst();call(as(post(path(p.session(),accept.route())),p.owner()).header("Idempotency-Key",accept.key()),accept.body(),200);
        commands.add(new Command("amendments",UUID.randomUUID().toString(),Map.of("expectedVersion",version(p.owner(),p.session()),"reason","Inspect again",
                "lateRecordIds",List.of(),"allocationChanges",List.of(allocation(p.records().getFirst(),p.lot(),"1",version(p.owner(),p.session()))),"extendedReviewRecordIds",List.of())));
        var amend=commands.getLast();call(as(post(path(p.session(),amend.route())),p.owner()).header("Idempotency-Key",amend.key()),amend.body(),200);
        commands.add(new Command("reviewers",UUID.randomUUID().toString(),Map.of("expectedVersion",version(p.owner(),p.session()),"membershipId",membership(p.reviewer()),"reason","Retain reviewer")));
        var designation=commands.getLast();call(as(post(path(p.session(),designation.route())),p.owner()).header("Idempotency-Key",designation.key()),designation.body(),200);
        jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?",p.owner().user());
        var statuses=new ArrayList<Integer>();
        for(var command:commands)statuses.add(mvc.perform(as(post(path(p.session(),command.route())),p.owner()).header("Idempotency-Key",command.key())
                .contentType("application/json").content(json.writeValueAsString(command.body()))).andReturn().getResponse().getStatus());
        assertThat(statuses).allMatch(code->code==403||code==404);
    }
    @Test void reviewerHasBoundedCurrentCohortContextWithoutFarmWideMedicalAccess() throws Exception {
        Prepared p=prepared(10);var context=read(p.reviewer(),path(p.session(),"cohort-records?size=50"));
        assertThat(context.path("items").size()).isEqualTo(1);
        assertThat(context.at("/items/0/reviewRequired").asBoolean()).isTrue();
        assertThat(context.at("/items/0/performerId").asText()).isEqualTo(p.owner().user().toString());
        assertThat(read(p.owner(),path(p.session(),"cohort-records?size=50")).path("items").size()).isEqualTo(10);
        assertThat(read(p.owner(),path(p.session(),"reviewers")).path("membershipId").asText()).isEqualTo(membership(p.reviewer()).toString());
        call(as(get(path(p.session(),"cohort-records?size=51")),p.reviewer()),null,400);
        call(as(get(path(p.session(),"cohort-records")),worker(p.owner())),null,403);
    }
    @Test void designatedReviewerCanDiscoverOnlyDesignatedSessions() throws Exception {
        Prepared p=prepared(1);UUID other=opened(p.owner(),null);
        var items=read(p.reviewer(),"/vaccination-execution-sessions").path("items");
        assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).path("id").asText()).isEqualTo(p.session().toString());
        call(as(get(path(other,"samples")),p.reviewer()),null,403);
    }
    @Test void reviewMailUsesOwnerPreferenceAndReplayHasOneBoundDeliveryIntent() throws Exception {
        Prepared p=prepared(1);
        jdbc.update("INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone) VALUES (?, ?,ARRAY['HEALTH'],ARRAY['EMAIL'],false,'Asia/Ho_Chi_Minh')",
                UUID.randomUUID(),membership(p.owner()));
        var body=reviewBody(p.records().getFirst(),"DISPUTED",version(p.owner(),p.session()));String key=UUID.randomUUID().toString();
        for(int i=0;i<2;i++)call(as(post(path(p.session(),"reviews")),p.reviewer()).header("Idempotency-Key",key),body,200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",Long.class,"vaccination:"+p.owner().farm()+":%")).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification_deliveries d JOIN notification_events e ON e.id=d.event_id
                WHERE e.farm_id=? AND e.related_resource_id=? AND e.event_params->>'eventType'='DISPUTE'
                    AND d.channel='EMAIL' AND d.state='PENDING'
                """,Long.class,p.owner().farm(),p.session())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND event_params::text LIKE '%Independent observation%'",Long.class,p.owner().farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND verification_event_key LIKE '%:DISPUTE'",Long.class,p.owner().farm())).isZero();
    }
    @Test void ownerPerformerNeedsIndependentReviewer() throws Exception {
        Prepared p=prepared(1);UUID record=p.records().getFirst();
        write(p.owner(),path(p.session(),"reviews"),reviewBody(record,"CONFIRMED",version(p.owner(),p.session())),403);
        assertThat(read(p.reviewer(),path(p.session(),"samples")).size()).isEqualTo(1);
        review(p,record,"CONFIRMED",200);confirm(p);
        assertThat(resolve(p,"ACCEPT",200).path("status").asText()).isEqualTo("ACCEPTED");
        assertThat(verification(p.owner(),record).path("status").asText()).isEqualTo("VERIFIED");
    }
    @Test void revokedReviewerCannotConfirmEvenOnReplay() throws Exception {
        Prepared p=prepared(1);var body=reviewBody(p.records().getFirst(),"CONFIRMED",version(p.owner(),p.session()));String key=UUID.randomUUID().toString();
        call(as(post(path(p.session(),"reviews")),p.reviewer()).header("Idempotency-Key",key),body,200);
        Actor replacement=worker(p.owner());designate(p.owner(),p.session(),replacement);
        call(as(post(path(p.session(),"reviews")),p.reviewer()).header("Idempotency-Key",key),body,403);
        assertThat(read(replacement,path(p.session(),"samples")).size()).isEqualTo(1);
        assertThat(verification(p.owner(),p.records().getFirst()).path("status").asText()).isEqualTo("VERIFIED");
    }
    @Test void oneDisputedSampleBlocksSessionNotClinicalProgress() throws Exception {
        Prepared p=prepared(1);UUID record=p.records().getFirst();
        assertThat(review(p,record,"DISPUTED",200).path("status").asText()).isEqualTo("DISPUTED");
        assertThat(verification(p.owner(),record).path("status").asText()).isEqualTo("DISPUTED");
        resolve(p,"ACCEPT",409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE id=?",Integer.class,record)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_decisions WHERE session_id=?",Integer.class,p.session())).isEqualTo(1);
        review(p,record,"CONFIRMED",200);confirm(p);resolve(p,"ACCEPT",200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_decisions WHERE session_id=?",Integer.class,p.session())).isEqualTo(2);
    }
    @Test void inconclusiveNotAccepted() throws Exception {
        Prepared p=prepared(1);review(p,p.records().getFirst(),"INCONCLUSIVE",200);confirm(p);resolve(p,"ACCEPT",409);
    }
    @Test void acceptDoesNotVerifyUnsampledRecords() throws Exception {
        Prepared p=prepared(10);UUID selected=UUID.fromString(read(p.owner(),path(p.session(),"samples")).get(0).path("recordId").asText());
        review(p,selected,"CONFIRMED",200);confirm(p);resolve(p,"ACCEPT",200);
        for(UUID record:p.records())assertThat(verification(p.owner(),record).path("status").asText())
                .isEqualTo(record.equals(selected)?"VERIFIED":"NOT_REQUIRED");
    }
    @Test void repeatReviewDoesNotDuplicateMailOrNotifications() throws Exception {
        Prepared p=prepared(1);String key=UUID.randomUUID().toString();var body=reviewBody(p.records().getFirst(),"DISPUTED",version(p.owner(),p.session()));
        var first=call(as(post(path(p.session(),"reviews")),p.reviewer()).header("Idempotency-Key",key),body,200);
        long count=jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND related_resource_type='VACCINATION_SESSION'",Long.class,p.owner().farm());
        var replay=call(as(post(path(p.session(),"reviews")),p.reviewer()).header("Idempotency-Key",key),body,200);
        assertThat(replay).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND related_resource_type='VACCINATION_SESSION'",Long.class,p.owner().farm())).isEqualTo(count);
        assertThat(count).isGreaterThanOrEqualTo(2);
        call(as(get(path(p.session(),"samples")),worker(p.owner())),null,403);
    }
    @Test void emptyCancellationRequiresBalancedMaterials() throws Exception {
        Actor owner=owner(),reviewer=worker(owner);UUID session=opened(owner,null),lot=lot(owner,"DOSE");move(owner,session,lot,"ISSUE","2");
        Map<String,Object> body=Map.of("kind","CANCEL","expectedVersion",version(owner,session),"reason","Unused session");
        write(owner,path(session,"resolutions"),body,409);move(owner,session,lot,"RETURN_USABLE","2");designate(owner,session,reviewer);
        for(var m:read(owner,path(session,"movements")).path("items"))write(reviewer,path(session,"movements/"+m.path("id").asText()+"/confirm"),Map.of("expectedVersion",version(owner,session),"reason","Counted"),200);
        var result=write(owner,path(session,"resolutions"),Map.of("kind","CANCEL","expectedVersion",version(owner,session),"reason","Unused session"),200);
        assertThat(result.path("status").asText()).isEqualTo("CANCELLED");
    }
}
