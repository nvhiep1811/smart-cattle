package com.smartcattle.core_service.integration.operations.vaccination;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Real HTTP/DB lifecycle; only the external file storage/scanner are fixture ports. */
class VaccinationVerificationEndToEndIntegrationTest extends VaccinationEvidenceFixture {
    @ParameterizedTest @ValueSource(strings={"BASIC","PHOTO","DUAL_CONFIRMATION"})
    void completedClinicalRecordsAndPrivateIndependentAcceptanceStaySeparate(String mode) throws Exception {
        var owner = owner(); var performer = worker(owner); var reviewer = worker(owner);
        var create = session(null, membership(performer)); create.put("policy", Map.of("mode",mode,"samplePercent",10));
        UUID session = UUID.fromString(open(owner,write(owner,"/vaccination-execution-sessions",create,201)).path("id").asText());
        UUID lot = lot(owner,"DOSE"); move(owner,session,lot,"ISSUE","2");
        var records = new ArrayList<UUID>();
        for (int index=0;index<2;index++) {
            var actual = actual(cattle(owner)); actual.put("executionSessionId",session);
            UUID record = UUID.fromString(write(performer,"/vaccination-records",actual,201).path("id").asText());
            records.add(record); allocate(performer,session,record,lot,"1");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE execution_session_id=?",Integer.class,session)).isEqualTo(2);
        if (!mode.equals("BASIC")) {
            for (String kind:List.of("VIAL_LABEL_BEFORE","EMPTY_VIAL"))
                write(performer,path(session,"evidence"),evidence(performer,session,upload(performer,session,true),kind),201);
            for (UUID record:records) {
                var proof = new HashMap<String,Object>(evidence(performer,session,upload(performer,session,true),"CATTLE_IDENTIFICATION"));
                proof.put("recordId",record); write(performer,path(session,"evidence"),proof,201);
            }
        }
        write(owner,path(session,"reviewers"),Map.of("membershipId",membership(reviewer),"expectedVersion",version(owner,session),"reason","Independent visit"),200);
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),200);
        assertThat(read(owner,path(session,"samples"))).hasSize(1);
        call(as(post(path(session,"reviews")),performer).header("Idempotency-Key",UUID.randomUUID()),Map.of("recordId",records.get(0),
                "outcome","CONFIRMED","observedAt","2026-10-01T11:00:00","method","ON_SITE","note","Own report",
                "expectedVersion",version(owner,session)),403);
        write(reviewer,path(session,"movements/"+lastMovement(session)+"/confirm"),Map.of("expectedVersion",version(owner,session),"reason","Counted independently"),200);
        var context = read(reviewer,path(session,"cohort-records")).path("items");
        assertThat(context).hasSize(mode.equals("DUAL_CONFIRMATION")?2:1);
        for (var input:context) {
            write(reviewer,path(session,"reviews"),Map.of("recordId",input.path("recordId").asText(),"outcome","CONFIRMED",
                    "observedAt","2026-10-01T11:00:00","method","ON_SITE","note","Independent visit","expectedVersion",version(owner,session)),200);
        }
        UUID key = UUID.randomUUID();
        var resolution = Map.of("kind","ACCEPT","expectedVersion",version(owner,session),"reason","Checked balance and review");
        var accepted = call(as(post(path(session,"resolutions")),owner).header("Idempotency-Key",key),resolution,200);
        long notifications = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?",Long.class,owner.farm());
        var replay = call(as(post(path(session,"resolutions")),owner).header("Idempotency-Key",key),resolution,200);
        assertThat(accepted.path("status").asText()).isEqualTo("ACCEPTED");
        assertThat(replay).isEqualTo(accepted);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_session_resolutions WHERE session_id=? AND kind='ACCEPT'",Integer.class,session)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?",Long.class,owner.farm())).isEqualTo(notifications);
        int verified=0;
        for(UUID record:records) {
            String status=verification(owner,record).path("status").asText();
            assertThat(status).isIn("VERIFIED","NOT_REQUIRED");
            if(status.equals("VERIFIED"))verified++;
        }
        assertThat(verified).isEqualTo(mode.equals("DUAL_CONFIRMATION")?2:1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE execution_session_id=?",Integer.class,session)).isEqualTo(2);
    }
}
