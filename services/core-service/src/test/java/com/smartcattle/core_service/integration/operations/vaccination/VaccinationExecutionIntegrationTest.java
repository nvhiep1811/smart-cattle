package com.smartcattle.core_service.integration.operations.vaccination;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class VaccinationExecutionIntegrationTest extends VaccinationVerificationFixture {
    @Test void legacyNotAutoVerified() throws Exception {
        var owner=owner(); var cattle=cattle(owner);
        UUID legacy=UUID.fromString(write(owner,"/vaccination-records",actual(cattle),201).path("id").asText());
        jdbc.update("UPDATE vaccination_records SET created_at=(SELECT activated_at-interval '1 second' FROM vaccination_verification_activation) WHERE id=?",legacy);
        assertThat(verification(owner,legacy).path("status").asText()).isEqualTo("LEGACY_UNVERIFIED");
        UUID current=UUID.fromString(write(owner,"/vaccination-records",actual(cattle),201).path("id").asText());
        assertThat(verification(owner,current).path("status").asText()).isEqualTo("NOT_REQUIRED");
        assertThat(read(owner,"/vaccination-records/"+legacy).path("vaccineName").asText()).isEqualTo("Vaccine A");
    }
    @Test void multipleSessionsOneScheduleOneProductEach() throws Exception {
        var owner = owner(); var worker = worker(owner); var cattle = cattle(owner);
        var schedule = schedule(owner, cattle, worker);
        var body = session(schedule, membership(worker));
        var first = write(owner, "/vaccination-execution-sessions", body, 201);
        var second = write(owner, "/vaccination-execution-sessions", body, 201);
        assertThat(first.path("id").asText()).isNotEqualTo(second.path("id").asText());
        assertThat(first.path("status").asText()).isEqualTo("DRAFT");
        assertThat(first.at("/policy/mode").asText()).isEqualTo("BASIC");
        assertThat(first.at("/policy/samplePercent").asInt()).isEqualTo(10);
        assertThat(read(owner, "/vaccination-execution-sessions").at("/page/totalElements").asInt()).isEqualTo(2);
        assertThat(open(owner, first).path("status").asText()).isEqualTo("OPEN");
    }

    @Test void openLocksPolicy() throws Exception {
        var owner=owner(); var body=session(null,null);
        body.put("policy",Map.of("mode","BASIC","samplePercent",25));
        var created=write(owner,"/vaccination-execution-sessions",body,201);
        var opened=open(owner,created);
        assertThat(opened.at("/policy/samplePercent").asInt()).isEqualTo(25);
        assertThat(opened.path("version").asLong()).isEqualTo(2);
        write(owner,"/vaccination-execution-sessions/"+created.path("id").asText()+"/open",
                Map.of("expectedVersion",2),409);
        assertThat(read(owner,"/vaccination-execution-sessions/"+created.path("id").asText()).path("policy")).isEqualTo(opened.path("policy"));
        body.put("policy",Map.of("mode","PHOTO","samplePercent",10));
        var photo=write(owner,"/vaccination-execution-sessions",body,201);
        write(owner,"/vaccination-execution-sessions/"+photo.path("id").asText()+"/open",Map.of("expectedVersion",1),409);
        body.put("policy",Map.of("mode","BASIC","samplePercent",0));
        write(owner,"/vaccination-execution-sessions",body,400);
    }

    @Test void sessionFarmScheduleAssigneeMustMatch() throws Exception {
        var owner=owner(); var worker=worker(owner); var other=worker(owner); var foreign=owner();
        var cattle=cattle(owner); var schedule=schedule(owner,cattle,worker);
        var body=session(schedule,membership(other));
        write(owner,"/vaccination-execution-sessions",body,400);
        body=session(schedule,membership(worker));
        write(worker,"/vaccination-execution-sessions",body,403);
        var created=write(owner,"/vaccination-execution-sessions",body,201); open(owner,created);
        String path="/vaccination-execution-sessions/"+created.path("id").asText();
        assertThat(read(worker,path).path("id")).isEqualTo(created.path("id"));
        call(as(get(path),other),null,404); call(as(get(path),foreign),null,404);
        assertThat(read(other,"/vaccination-execution-sessions").path("items")).isEmpty();
        body=session(schedule,membership(worker)); write(foreign,"/vaccination-execution-sessions",body,404);
        body=session(null,membership(foreign)); write(owner,"/vaccination-execution-sessions",body,404);
        var request=actual(cattle); request.put("executionSessionId",created.path("id").asText());
        write(owner,"/vaccination-records",request,400); // Ad-hoc actual cannot be attached to a scheduled session.
        request.put("scheduleId",schedule);
        request.put("targetId",read(owner,"/vaccination-schedules/"+schedule+"/targets").at("/items/0/id").asText());
        write(other,"/vaccination-records",request,403);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?",membership(worker));
        call(as(get(path),worker),null,403);
    }

    @Test void optionalSessionOldReceiptReplayUnchanged() throws Exception {
        var owner=owner(); var cattle=cattle(owner); var body=actual(cattle); String key=UUID.randomUUID().toString();
        var first=call(as(post("/vaccination-records"),owner).header("Idempotency-Key",key),body,201);
        String original="{\"cattleId\":\""+cattle+"\",\"scheduleId\":null,\"targetId\":null,\"vaccineName\":\"Vaccine A\",\"dosage\":\"2 ml\",\"vaccinatedAt\":\"2026-01-02T10:00:00\",\"vaccineLot\":\"LOT-1\",\"reaction\":\"None\",\"note\":null}";
        String oldHash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original.getBytes(StandardCharsets.UTF_8)));
        assertThat(jdbc.queryForObject("SELECT request_hash FROM cattle_command_receipts WHERE farm_id=? AND command_key=?",String.class,owner.farm(),key)).isEqualTo(oldHash);
        jdbc.update("UPDATE cattle_command_receipts SET response=response-'executionSessionId' WHERE farm_id=? AND command_key=?",owner.farm(),key);
        body.put("executionSessionId",null);
        var replay=call(as(post("/vaccination-records"),owner).header("Idempotency-Key",key),body,201);
        assertThat(replay.path("id")).isEqualTo(first.path("id"));
        assertThat(jdbc.queryForObject("SELECT jsonb_exists(response,'executionSessionId') FROM cattle_command_receipts WHERE farm_id=? AND command_key=?",Boolean.class,owner.farm(),key)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE farm_id=?",Long.class,owner.farm())).isEqualTo(1);
    }

    @Test void sessionLinkAndActualRollbackTogether() throws Exception {
        var owner=owner(); var cattle=cattle(owner); var schedule=schedule(owner,cattle,null);
        var created=write(owner,"/vaccination-execution-sessions",session(schedule,null),201);
        var request=actual(cattle); request.put("scheduleId",schedule);
        UUID target=UUID.fromString(read(owner,"/vaccination-schedules/"+schedule+"/targets").at("/items/0/id").asText());
        request.put("targetId",target); request.put("executionSessionId",created.path("id").asText());
        write(owner,"/vaccination-records",request,409);
        open(owner,created);
        // Synthetic failure on this fixture's farm only proves rollback of medical/sync/receipt side effects.
        jdbc.execute("ALTER TABLE vaccination_execution_record_links ADD CONSTRAINT v_execution_fixture_failure CHECK (farm_id <> '"+owner.farm()+"'::uuid)");
        try {write(owner,"/vaccination-records",request,409);}
        finally {jdbc.execute("ALTER TABLE vaccination_execution_record_links DROP CONSTRAINT v_execution_fixture_failure");}
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE farm_id=?",Long.class,owner.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM vaccination_targets WHERE id=?",String.class,target)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND route='/vaccination-records'",Long.class,owner.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=? AND entity_type='VACCINATION_RECORD'",Long.class,owner.farm())).isZero();
        var actual=write(owner,"/vaccination-records",request,201);
        assertThat(verification(owner,UUID.fromString(actual.path("id").asText())).path("status").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(jdbc.queryForObject("SELECT status FROM vaccination_targets WHERE id=?",String.class,target)).isEqualTo("COMPLETED");
    }

    @Test void submittedSessionDoesNotLoseDelayedActual() throws Exception {
        var owner=owner(); var created=write(owner,"/vaccination-execution-sessions",session(null,null),201); open(owner,created);
        UUID session=UUID.fromString(created.path("id").asText());
        for(String state:new String[]{"SUBMITTED","UNDER_REVIEW","ACCEPTED","DISPUTED","CANCELLED"}) {
            jdbc.update("UPDATE vaccination_execution_sessions SET status=?,version=version+1 WHERE id=?",state,session);
            var request=actual(cattle(owner)); request.put("executionSessionId",session);
            UUID id=UUID.fromString(write(owner,"/vaccination-records",request,201).path("id").asText());
            assertThat(read(owner,"/vaccination-execution-sessions/"+session).path("status").asText()).isEqualTo(state);
            assertThat(jdbc.queryForObject("SELECT association_kind FROM vaccination_execution_record_links WHERE record_id=?",String.class,id)).isEqualTo("LATE");
            assertThat(verification(owner,id).path("status").asText()).isEqualTo("PENDING_REVIEW");
        }
    }
}
