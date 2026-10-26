package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.integration.operations.vaccination.VaccinationVerificationFixture.Actor;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class VaccinationSubmissionIntegrationTest extends VaccineLedgerFixture {
    record Prepared(Actor owner, UUID session, UUID lot, List<UUID> records) {}
    Prepared prepared(int count, Actor assigned) throws Exception {
        Actor owner=assigned==null?owner():assigned;
        UUID session=opened(owner,null), lot=lot(owner,"DOSE");
        move(owner,session,lot,"ISSUE",Integer.toString(count));
        var records=new ArrayList<UUID>();
        for(int i=0;i<count;i++){
            UUID record=record(owner,session);records.add(record);allocate(owner,session,record,lot,"1");
        }
        return new Prepared(owner,session,lot,records);
    }
    JsonNode submit(Prepared data) throws Exception {
        return write(data.owner(),path(data.session(),"submissions"),Map.of("expectedVersion",version(data.owner(),data.session())),200);
    }
    @Test void retryReturnsSameSampleIds() throws Exception {
        Prepared data=prepared(1,null);long version=version(data.owner(),data.session());
        Map<String,Object> body=Map.of("expectedVersion",version);String key=UUID.randomUUID().toString();
        var first=call(as(post(path(data.session(),"submissions")),data.owner()).header("Idempotency-Key",key),body,200);
        var samples=read(data.owner(),path(data.session(),"samples"));
        var replay=call(as(post(path(data.session(),"submissions")),data.owner()).header("Idempotency-Key",key),body,200);
        assertThat(replay).isEqualTo(first);
        assertThat(read(data.owner(),path(data.session(),"samples"))).isEqualTo(samples);
        assertThat(samples.size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_cohorts WHERE session_id=?",Integer.class,data.session())).isEqualTo(1);
        write(data.owner(),path(data.session(),"submissions"),Map.of("expectedVersion",first.path("version").asLong()),409);
        call(as(post(path(data.session(),"submissions")),data.owner()).header("Idempotency-Key",key),Map.of("expectedVersion",version+1),409);
    }
    @Test void zeroActualCannotSubmit() throws Exception {
        Actor owner=owner();UUID session=opened(owner,null);
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),409);
        assertThat(read(owner,path(session,"").replaceAll("/$","")).path("status").asText()).isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_cohorts WHERE session_id=?",Integer.class,session)).isZero();
    }
    @Test void missingAllocationOrUnbalancedLedgerDoesNotFreeze() throws Exception {
        Actor owner=owner();UUID session=opened(owner,null), lot=lot(owner,"DOSE"), record=record(owner,session);
        move(owner,session,lot,"ISSUE","2");
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),409);
        allocate(owner,session,record,lot,"1");
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_samples WHERE session_id=?",Integer.class,session)).isZero();
        move(owner,session,lot,"RETURN_USABLE","1");
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),200);
    }
    @Test void cohortCannotBeMutatedByNewActual() throws Exception {
        Prepared data=prepared(1,null);submit(data);
        String snapshot=jdbc.queryForObject("SELECT allocations::text FROM vaccination_review_cohort_records WHERE session_id=?",String.class,data.session());
        var samples=read(data.owner(),path(data.session(),"samples"));
        UUID late=record(data.owner(),data.session());
        assertThat(read(data.owner(),path(data.session(),"samples"))).isEqualTo(samples);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_cohort_records WHERE session_id=?",Integer.class,data.session())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT allocations::text FROM vaccination_review_cohort_records WHERE session_id=?",String.class,data.session())).isEqualTo(snapshot);
        assertThat(verification(data.owner(),late).path("status").asText()).isEqualTo("PENDING_REVIEW");
        write(data.owner(),path(data.session(),"allocations"),allocation(data.records().getFirst(),data.lot(),"1",version(data.owner(),data.session())),409);
    }
    @Test void workerCannotReadSamples() throws Exception {
        Actor owner=owner(), worker=worker(owner);UUID session=opened(owner,worker),lot=lot(owner,"DOSE");
        move(owner,session,lot,"ISSUE","1");UUID record=record(owner,session);allocate(owner,session,record,lot,"1");
        write(owner,path(session,"submissions"),Map.of("expectedVersion",version(owner,session)),200);
        call(as(get(path(session,"samples")),worker),null,403);
        // A per-record status read must not disclose the sample through PENDING versus NOT_REQUIRED.
        call(as(get("/vaccination-records/verification?recordIds="+record),worker),null,403);
        Actor foreign=owner();call(as(get(path(session,"samples")),foreign),null,404);
    }
    @Test void unsampledRecordsNotVerified() throws Exception {
        Prepared data=prepared(10,null);submit(data);
        var samples=read(data.owner(),path(data.session(),"samples"));
        assertThat(samples.size()).isEqualTo(1);
        String selected=samples.get(0).path("recordId").asText();
        for(UUID record:data.records())assertThat(verification(data.owner(),record).path("status").asText())
                .isEqualTo(record.toString().equals(selected)?"PENDING_REVIEW":"NOT_REQUIRED");
    }
}
